package com.websquare.idea.web;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.impl.cache.CacheManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.UsageSearchContext;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import com.websquare.idea.lang.WsXmlUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 화면에 붙일 서버 쪽 파일을 호출 사슬을 따라가며 찾습니다.
 *
 * <pre>
 * 화면 Submission action
 *   → Controller   (@RequestMapping 값이 그 action 인 자바 파일)
 *   → Service      (Controller 가 들고 있는 ~Service 타입)
 *   → ServiceImpl  (그 Service 를 implements 하는 클래스, 또는 ~ServiceImpl)
 *   → Mapper       (ServiceImpl 이 들고 있는 ~Mapper / ~Dao 타입)
 *   → Mybatis      (그 Mapper 를 namespace 로 쓰는 매퍼 XML)
 * </pre>
 *
 * 자바 PSI 를 쓰지 않고 글자로 찾습니다. 그래서 Java 플러그인이 없어도 돌고,
 * 프레임워크가 애너테이션을 어떻게 쓰든(필드 주입·생성자 주입·@Resource) 영향이 적습니다.
 * 찾은 것만 돌려주고, 못 찾은 것은 비워 둡니다.
 */
public final class WsAutoLink {

    private static final Logger LOG = Logger.getInstance(WsAutoLink.class);

    /**
     * 탭 id → 찾은 파일들. 한 화면이 컨트롤러·서비스를 여러 개 쓸 수 있습니다.
     * flows 는 같은 분석의 메서드 단위 흐름이고, signature 는 그때의 Submission action 목록입니다.
     */
    public record Result(Map<String, List<VirtualFile>> found, List<String> notes,
                         List<WsCallChain.Flow> flows, String signature) {
    }

    static final Pattern MAPPING = Pattern.compile(
            "@(?:Request|Get|Post|Put|Delete|Patch)Mapping\\s*\\(([^)]*)\\)", Pattern.DOTALL);

    /** 필드·파라미터로 들고 있는 협력 객체 타입. 접미사로 고릅니다. */
    private static final Pattern TYPE = Pattern.compile(
            "\\b([A-Z][A-Za-z0-9_]*(?:Service|ServiceImpl|Mapper|Dao|DAO|Repository))\\b");

    private WsAutoLink() {
    }

    /**
     * 화면에 붙일 파일을 찾습니다.
     *
     * 먼저 {@link WsCallChain} 으로 <b>메서드 단위</b> 흐름을 따라갑니다 — 그 화면의
     * action 이 실제로 부르는 Service·DAO·쿼리만 나옵니다. 메서드 안에서 호출을 못
     * 찾은 곳만 예전처럼 <b>파일 단위</b>(그 클래스가 들고 있는 타입 전부)로 물러납니다.
     * 그래서 예전보다 덜 찾는 일은 없습니다.
     */
    public static @NotNull Result run(@NotNull Project project, @NotNull VirtualFile screen) {
        List<String> notes = new ArrayList<>();
        List<WsCallChain.Submission> subs = WsCallChain.submissions(project, screen);
        String signature = WsCallChain.signature(subs);
        if (subs.isEmpty()) {
            notes.add("화면에서 Submission 의 action 을 찾지 못했습니다.");
            return new Result(new LinkedHashMap<>(), notes, List.of(), signature);
        }
        List<WsCallChain.Flow> flows = WsCallChain.flows(project, subs);
        Map<String, List<VirtualFile>> found = WsCallChain.filesByKind(flows);

        Set<String> reported = new LinkedHashSet<>();
        for (WsCallChain.Flow flow : flows) {
            String who = flow.submission().id().isEmpty() ? flow.submission().action()
                    : flow.submission().id() + " (" + flow.submission().action() + ")";
            for (String note : flow.notes()) {
                if (reported.add(who + note)) notes.add(who + ": " + note);
            }
            for (WsCallChain.Node root : flow.roots()) fallback(project, root, found, notes, who, reported);
        }
        return new Result(found, notes, flows, signature);
    }

    /** 메서드 단위로 막힌 곳을 파일 단위로 메웁니다. */
    private static void fallback(Project project, WsCallChain.Node node, Map<String, List<VirtualFile>> found,
                                 List<String> notes, String who, Set<String> reported) {
        VirtualFile vf = node.file();
        if (vf != null && node.children().isEmpty()) {
            switch (node.kind()) {
                case "controller" -> {
                    List<VirtualFile> services = resolveTypes(project, List.of(vf), "Service");
                    add(found, "service", services);
                    List<VirtualFile> impls = new ArrayList<>();
                    for (VirtualFile service : services) {
                        VirtualFile impl = findImpl(project, service);
                        if (impl != null && !impls.contains(impl)) impls.add(impl);
                    }
                    add(found, "serviceImpl", impls);
                    List<VirtualFile> mappers = resolveTypes(project, impls.isEmpty() ? services : impls,
                            "Mapper", "Dao", "DAO", "Repository");
                    add(found, "mapper", mappers);
                    for (VirtualFile mapper : mappers) {
                        VirtualFile xml = findMybatisXml(project, mapper);
                        if (xml != null) add(found, "mybatis", List.of(xml));
                    }
                    if (!services.isEmpty() && reported.add(who + vf.getPath())) {
                        notes.add(who + ": " + node.label() + " — " + node.note()
                                + ". 클래스 전체 기준으로 찾았습니다.");
                    }
                }
                case "service", "serviceImpl" -> {
                    List<VirtualFile> mappers = resolveTypes(project, List.of(vf), "Mapper", "Dao", "DAO", "Repository");
                    add(found, "mapper", mappers);
                    for (VirtualFile mapper : mappers) {
                        VirtualFile xml = findMybatisXml(project, mapper);
                        if (xml != null) add(found, "mybatis", List.of(xml));
                    }
                }
                case "mapper" -> {
                    VirtualFile xml = findMybatisXml(project, vf);
                    if (xml != null) add(found, "mybatis", List.of(xml));
                    if (node.note() != null && reported.add(who + node.label())) {
                        notes.add(who + ": " + node.label() + " — " + node.note());
                    }
                }
                default -> {
                }
            }
        } else if (vf == null && node.note() != null && reported.add(who + node.label())) {
            notes.add(who + ": " + node.label() + " — " + node.note());
        }
        for (WsCallChain.Node child : node.children()) fallback(project, child, found, notes, who, reported);
    }

    private static void add(Map<String, List<VirtualFile>> found, String kind, List<VirtualFile> files) {
        if (files.isEmpty()) return;
        List<VirtualFile> list = found.computeIfAbsent(kind, k -> new ArrayList<>());
        for (VirtualFile f : files) if (!list.contains(f)) list.add(f);
    }

    /** 찾은 컨트롤러와 그 안의 매핑 위치(글자 오프셋). */
    public record Hit(VirtualFile file, int offset) {
    }

    /**
     * 요청 URL 하나를 처리하는 컨트롤러와 그 매핑 자리.
     *
     * 자동 연결과 <b>같은 탐색</b>을 씁니다. 낱말 인덱스로 후보를 좁히고,
     * 애너테이션 값 안에서 먼저 찾고 없으면 매핑을 가진 파일 전체에서 찾습니다.
     */
    public static @Nullable Hit findActionTarget(@NotNull Project project, @NotNull String action) {
        String url = action.trim();
        int q = url.indexOf('?');
        if (q >= 0) url = url.substring(0, q);
        if (url.isBlank()) return null;

        List<String> tried = new ArrayList<>();
        List<VirtualFile> files = findControllers(project, Set.of(url), tried);
        List<String> needles = needlesOf(url);
        for (VirtualFile vf : files) {
            String text = textOf(vf);
            if (text == null) continue;
            for (String needle : needles) {
                Matcher m = MAPPING.matcher(text);
                while (m.find()) {
                    if (m.group(1).contains(needle)) return new Hit(vf, m.start());
                }
            }
            // 파일은 찾았지만 매핑이 쪼개져 있어 자리를 못 집은 경우
            for (String needle : needles) {
                int at = text.indexOf(needle);
                if (at >= 0) return new Hit(vf, at);
            }
            return new Hit(vf, 0);
        }
        return null;
    }

    // ---------- 단계별 ----------

    /** 화면 XML 의 submission action 목록. */
    static @NotNull Set<String> submissionActions(@NotNull Project project, @NotNull VirtualFile screen) {
        return ReadAction.compute(() -> {
            Set<String> out = new LinkedHashSet<>();
            PsiFile psi = PsiManager.getInstance(project).findFile(screen);
            if (psi == null || !WsXmlUtil.isWebSquareXml(psi)) return out;
            for (XmlTag tag : PsiTreeUtil.findChildrenOfType(psi, XmlTag.class)) {
                if (!"submission".equals(WsXmlUtil.localName(tag))) continue;
                String action = tag.getAttributeValue("action");
                if (action == null) continue;
                String a = action.trim();
                int q = a.indexOf('?');
                if (q >= 0) a = a.substring(0, q);
                // 표현식으로 만든 주소는 글자로 맞출 수 없습니다.
                if (a.isEmpty() || a.contains("+") || a.contains("$")) continue;
                out.add(a);
            }
            return out;
        });
    }

    /**
     * action 을 처리하는 자바 파일 전부. 화면이 여러 컨트롤러를 부를 수 있습니다.
     *
     * 두 번에 걸쳐 찾습니다.
     * <ol>
     *   <li>매핑 애너테이션의 값 안에 그 글자가 있는 파일 — 가장 확실합니다.</li>
     *   <li>없으면, 매핑 애너테이션을 가진 파일 가운데 그 글자가 아무 데나 있는 파일.
     *       클래스에 {@code @RequestMapping("/svc")}, 메서드에 {@code @RequestMapping("/qwejkqe")}
     *       처럼 경로가 쪼개져 있으면 한 애너테이션 안에 전체가 없어서 1단계로는 못 찾습니다.</li>
     * </ol>
     */
    static @NotNull List<VirtualFile> findControllers(@NotNull Project project,
                                                              @NotNull Set<String> actions,
                                                              @NotNull List<String> triedOut) {
        if (actions.isEmpty()) return List.of();
        Set<String> needles = new LinkedHashSet<>();
        for (String action : actions) {
            needles.addAll(needlesOf(action));
        }
        triedOut.addAll(needles);

        // 낱말 인덱스로 그 글자가 든 파일만 가져옵니다. 인덱스가 프로젝트 내용을
        // 모두 담고 있으므로, 비었으면 정말 없는 것입니다. 전체를 훑으면 큰
        // 프로젝트에서 읽기 잠금을 오래 쥐어 IDE 가 멈춥니다.
        List<VirtualFile> pool = byWords(project, needles);

        List<VirtualFile> strict = new ArrayList<>();
        List<VirtualFile> loose = new ArrayList<>();
        for (VirtualFile vf : pool) {
            if (!"java".equalsIgnoreCase(vf.getExtension())) continue;
            String text = textOf(vf);
            if (text == null) continue;
            if (!MAPPING.matcher(text).find()) continue;

            boolean inAnnotation = false;
            boolean anywhere = false;
            for (String needle : needles) {
                if (!text.contains(needle)) continue;
                anywhere = true;
                Matcher m = MAPPING.matcher(text);
                while (m.find()) {
                    if (m.group(1).contains(needle)) {
                        inAnnotation = true;
                        break;
                    }
                }
                if (inAnnotation) break;
            }
            if (inAnnotation) {
                if (!strict.contains(vf)) strict.add(vf);
            } else if (anywhere && !loose.contains(vf)) {
                loose.add(vf);
            }
        }
        return !strict.isEmpty() ? strict : loose;
    }

    /**
     * 그 낱말이 들어 있는 파일들. IDE 의 낱말 인덱스를 씁니다.
     *
     * 슬래시·점이 든 글자는 낱말이 아니므로 뺍니다. 인덱스를 쓸 수 없으면
     * 빈 목록을 돌려주고, 부르는 쪽이 전체 훑기로 넘어갑니다.
     */
    static @NotNull List<VirtualFile> byWords(@NotNull Project project,
                                                      @NotNull Set<String> needles) {
        List<VirtualFile> out = new ArrayList<>();
        for (String needle : needles) {
            if (needle.indexOf('/') >= 0 || needle.indexOf('.') >= 0) continue;
            try {
                VirtualFile[] files = ReadAction.compute(() ->
                        CacheManager.getInstance(project).getVirtualFilesWithWord(
                                needle, UsageSearchContext.ANY,
                                GlobalSearchScope.projectScope(project), true));
                for (VirtualFile vf : files) {
                    if (!out.contains(vf)) out.add(vf);
                }
            } catch (Throwable t) {
                LOG.debug("낱말 인덱스를 쓸 수 없습니다: " + needle, t);
            }
        }
        return out;
    }

    /**
     * action 하나에서 맞춰 볼 글자들. 구체적인 것부터 둡니다.
     *
     * 서블릿 매핑이 확장자를 붙이는 프로젝트가 많습니다. 화면은
     * {@code /user/userList.do} 를 부르는데 컨트롤러는
     * {@code @RequestMapping("/user/userList")} 로 적혀 있는 식입니다.
     * 그래서 확장자를 뗀 모양으로도 맞춰 봅니다. 컨텍스트 경로가 앞에
     * 붙어 있을 수 있어 마지막 조각으로도 맞춰 봅니다.
     *
     * 너무 짧은 글자는 엉뚱한 곳에 걸리므로 뺍니다.
     */
    static @NotNull List<String> needlesOf(@NotNull String action) {
        String a = action.startsWith("/") ? action.substring(1) : action;
        Set<String> out = new LinkedHashSet<>();
        // 점 앞부분을 먼저 봅니다. 컨트롤러에 적힌 것이 보통 그 모양입니다.
        for (String form : List.of(stripExt(a), a)) {
            if (form.isBlank()) continue;
            out.add(form);
            int slash = form.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < form.length()) out.add(form.substring(slash + 1));
        }
        List<String> kept = new ArrayList<>();
        for (String n : out) {
            if (n.length() >= 3) kept.add(n);
        }
        return kept;
    }

    /**
     * 마지막 조각에서 <b>첫 점부터</b> 뗍니다.
     *
     * 화면이 부르는 주소는 {@code Svcqwejkqe.pwkjson} 처럼 뒤에 붙는 부분이
     * 여러 조각일 수 있습니다. 컨트롤러에 적힌 것은 점 앞부분이므로 거기까지만 씁니다.
     * 경로 중간의 점은 건드리지 않습니다.
     */
    static @NotNull String stripExt(@NotNull String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.indexOf('.', slash + 1);
        return dot > 0 ? path.substring(0, dot) : path;
    }

    /** 그 파일이 들고 있는 타입 이름들. 접미사로 고릅니다. */
    private static @NotNull List<String> typesIn(@NotNull VirtualFile file, String... suffixes) {
        String text = textOf(file);
        if (text == null) return List.of();
        String self = file.getNameWithoutExtension();
        Set<String> out = new LinkedHashSet<>();
        Matcher m = TYPE.matcher(text);
        while (m.find()) {
            String name = m.group(1);
            if (name.equals(self)) continue;
            for (String suffix : suffixes) {
                if (name.endsWith(suffix)) {
                    out.add(name);
                    break;
                }
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * 여러 소스 파일이 들고 있는 타입들을 모두 자바 파일로 바꿉니다.
     * 접미사가 정확히 맞는 것(예: ~Service)을 앞에 둡니다.
     */
    static @NotNull List<VirtualFile> resolveTypes(@NotNull Project project,
                                                           @NotNull List<VirtualFile> sources,
                                                           String... suffixes) {
        String prefer = suffixes.length > 0 ? suffixes[0] : "";
        List<VirtualFile> exact = new ArrayList<>();
        List<VirtualFile> other = new ArrayList<>();
        for (VirtualFile source : sources) {
            for (String name : typesIn(source, suffixes)) {
                VirtualFile vf = byClassName(project, name);
                if (vf == null) continue;
                boolean isExact = name.endsWith(prefer) && !name.endsWith("Impl");
                List<VirtualFile> bucket = isExact ? exact : other;
                if (!bucket.contains(vf)) bucket.add(vf);
            }
        }
        List<VirtualFile> out = new ArrayList<>(exact);
        for (VirtualFile vf : other) {
            if (!out.contains(vf)) out.add(vf);
        }
        return out;
    }

    static @Nullable VirtualFile byClassName(@NotNull Project project, @NotNull String name) {
        Collection<VirtualFile> files = ReadAction.compute(() ->
                FilenameIndex.getVirtualFilesByName(name + ".java", GlobalSearchScope.projectScope(project)));
        for (VirtualFile vf : files) {
            if (inContent(project, vf)) return vf;
        }
        return null;
    }

    /** 그 Service 를 implements 하는 클래스. 이름 규칙(~Impl)을 먼저 봅니다. */
    static @Nullable VirtualFile findImpl(@NotNull Project project, @NotNull VirtualFile service) {
        String name = service.getNameWithoutExtension();
        VirtualFile byName = byClassName(project, name + "Impl");
        if (byName != null) return byName;

        // 그 이름이 나오는 파일만 인덱스로 가져와 봅니다.
        Pattern implementsIt = Pattern.compile("implements\\s+[^{]*\\b" + Pattern.quote(name) + "\\b");
        for (VirtualFile vf : byWords(project, Set.of(name))) {
            if (vf.equals(service) || !"java".equalsIgnoreCase(vf.getExtension())) continue;
            String text = textOf(vf);
            if (text == null) continue;
            if (implementsIt.matcher(text).find()) return vf;
        }
        return null;
    }

    /** 그 Mapper 를 namespace 로 쓰는 매퍼 XML. */
    static @Nullable VirtualFile findMybatisXml(@NotNull Project project,
                                                        @NotNull VirtualFile mapper) {
        String name = mapper.getNameWithoutExtension();
        Pattern ns = Pattern.compile("<mapper[^>]*namespace\\s*=\\s*[\"\']([^\"\']*\\b)?"
                + Pattern.quote(name) + "[\"\']");
        for (VirtualFile vf : byWords(project, Set.of(name))) {
            if (!"xml".equalsIgnoreCase(vf.getExtension())) continue;
            String text = textOf(vf);
            if (text == null || !text.contains("<mapper")) continue;
            if (ns.matcher(text).find()) return vf;
        }
        return null;
    }

    // ---------- 보조 ----------

    private static boolean inContent(@NotNull Project project, @NotNull VirtualFile vf) {
        return ReadAction.compute(() -> ProjectFileIndex.getInstance(project).isInContent(vf));
    }


    /**
     * 파일 내용. 백그라운드 스레드에서 부르므로 읽기 잠금 안에서 읽습니다.
     * 잠금 없이 읽으면 "Read access is allowed from inside read-action only" 로 막힙니다.
     */
    static @Nullable String textOf(@NotNull VirtualFile vf) {
        return ReadAction.compute(() -> {
            var doc = FileDocumentManager.getInstance().getDocument(vf);
            return doc == null ? null : doc.getText();
        });
    }
}
