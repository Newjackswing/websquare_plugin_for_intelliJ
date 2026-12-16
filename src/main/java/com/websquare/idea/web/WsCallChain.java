package com.websquare.idea.web;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import com.websquare.idea.lang.WsXmlUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 화면의 Submission 하나가 서버에서 어디로 흘러가는지 <b>메서드 단위</b>로 따라갑니다.
 *
 * <pre>
 * sbm_search (/user/selectUserList.do)
 *   Controller   UserController.selectUserList()     @RequestMapping 이 그 action 인 메서드
 *     Service    UserService.selectUserList()        그 메서드 본문에서 부른 것만
 *       Impl     UserServiceImpl.selectUserList()
 *         DAO    UserDAO.selectUserList()
 *           SQL  com.acme.UserMapper.selectUserList  매퍼 XML 의 그 쿼리
 * </pre>
 *
 * DAO 가 쿼리 아이디를 만드는 방식은 프로젝트마다 다릅니다.
 * {@code NAMESPACE + "id"}(상수), {@code "패키지.Mapper.id"}(문자열 그대로),
 * 다른 클래스·부모 클래스의 상수, {@code Mapper.class.getName()}, 문자열을 돌려주는
 * 메서드를 계산해서 찾습니다({@link WsJavaText#eval}). Mapper 인터페이스면
 * 인터페이스 전체 이름이 namespace, 메서드 이름이 id 입니다.
 *
 * 자바 PSI 없이 글자로 읽습니다({@link WsJavaText}). 큰 프로젝트에서 멈추지 않도록
 * 프로젝트를 훑지 않고 인덱스(파일 이름·낱말)만 씁니다. 백그라운드에서 부르세요.
 */
public final class WsCallChain {

    private WsCallChain() {
    }

    /** 화면의 Submission 하나. id 가 없으면 빈 글자. */
    public record Submission(String id, String action) {
    }

    /**
     * 흐름의 한 단계. kind 는 연결 탭 종류(controller·service·serviceImpl·mapper·mybatis).
     * file 이 null 이면 찾지 못한 것이고 note 에 이유가 있습니다.
     */
    public record Node(String kind, @Nullable VirtualFile file, int offset, String label,
                       List<Node> children, @Nullable String note) {
    }

    /** Submission 하나의 흐름. roots 는 보통 Controller 하나입니다. */
    public record Flow(Submission submission, List<Node> roots, List<String> notes) {
    }

    private static final int MAX_DEPTH = 6;
    private static final int MAX_CHILDREN = 30;

    private static final Pattern SERVICE_TYPE = Pattern.compile("[A-Z][\\w$]*(Service|ServiceImpl|Svc|SvcImpl|Facade|Biz|BizImpl)");
    private static final Pattern MAPPER_TYPE = Pattern.compile("[A-Z][\\w$]*(Mapper|Dao|DAO|Repository)");

    static boolean isService(String type) {
        return SERVICE_TYPE.matcher(type).matches();
    }

    static boolean isMapper(String type) {
        return MAPPER_TYPE.matcher(type).matches();
    }

    // ---------- 화면 ----------

    /** 화면 XML 의 Submission 들(나온 순서). 식으로 만든 action 은 뺍니다. */
    public static @NotNull List<Submission> submissions(@NotNull Project project, @NotNull VirtualFile screen) {
        return ReadAction.compute(() -> {
            List<Submission> out = new ArrayList<>();
            PsiFile psi = PsiManager.getInstance(project).findFile(screen);
            if (psi == null || !WsXmlUtil.isWebSquareXml(psi)) return out;
            for (XmlTag tag : PsiTreeUtil.findChildrenOfType(psi, XmlTag.class)) {
                if (!"submission".equals(WsXmlUtil.localName(tag))) continue;
                String action = tag.getAttributeValue("action");
                if (action == null) continue;
                String a = action.trim();
                int q = a.indexOf('?');
                if (q >= 0) a = a.substring(0, q);
                if (a.isEmpty() || a.contains("+") || a.contains("$")) continue;
                String id = tag.getAttributeValue("id");
                out.add(new Submission(id == null ? "" : id.trim(), a));
            }
            return out;
        });
    }

    /** action 목록을 한 줄로(정렬, 중복 없음). 자동 연결 뒤에 화면이 바뀌었는지 볼 때 씁니다. */
    public static @NotNull String signature(@NotNull List<Submission> subs) {
        Set<String> actions = new TreeSet<>();
        for (Submission s : subs) actions.add(s.action());
        return String.join("\n", actions);
    }

    // ---------- 흐름 ----------

    public static @NotNull List<Flow> flows(@NotNull Project project, @NotNull List<Submission> subs) {
        Ctx ctx = new Ctx(project);
        Map<String, Flow> byAction = new HashMap<>();
        List<Flow> out = new ArrayList<>();
        for (Submission sub : subs) {
            ProgressManager.checkCanceled();
            Flow known = byAction.get(sub.action());
            Flow flow = known != null ? new Flow(sub, known.roots(), known.notes()) : flow(ctx, sub);
            byAction.putIfAbsent(sub.action(), flow);
            out.add(flow);
        }
        return out;
    }

    private static Flow flow(Ctx ctx, Submission sub) {
        List<String> notes = new ArrayList<>();
        List<String> tried = new ArrayList<>();
        List<VirtualFile> controllers = WsAutoLink.findControllers(ctx.project, Set.of(sub.action()), tried);
        if (controllers.isEmpty()) {
            notes.add("Controller 를 찾지 못했습니다" + (tried.isEmpty() ? "" : " (찾아본 글자: " + String.join(", ", tried) + ")"));
            return new Flow(sub, List.of(), notes);
        }
        List<Node> roots = new ArrayList<>();
        for (VirtualFile vf : controllers) {
            roots.add(controllerNode(ctx, vf, sub.action()));
        }
        return new Flow(sub, roots, notes);
    }

    private static Node controllerNode(Ctx ctx, VirtualFile vf, String action) {
        String text = ctx.text(vf);
        String cls = vf.getNameWithoutExtension();
        if (text == null) return new Node("controller", vf, 0, cls, List.of(), "파일을 읽지 못했습니다");

        // 매핑 애너테이션 값에 action 조각이 든 자리. 구체적인 조각부터 봅니다.
        String masked = WsJavaText.stripComments(text);
        String structure = WsJavaText.mask(text);
        List<WsJavaText.Method> methods = WsJavaText.methods(text);
        int annotationEnd = -1, annotationStart = -1;
        outer:
        for (String needle : WsAutoLink.needlesOf(action)) {
            Matcher m = WsAutoLink.MAPPING.matcher(masked);
            while (m.find()) {
                if (m.group(1).contains(needle) && WsJavaText.methodAfter(structure, methods, m.end()) != null) {
                    annotationStart = m.start();
                    annotationEnd = m.end();
                    break outer;
                }
            }
        }
        WsJavaText.Method method = annotationEnd < 0 ? null : WsJavaText.methodAfter(structure, methods, annotationEnd);
        if (method == null) {
            return new Node("controller", vf, Math.max(annotationStart, 0), cls, List.of(),
                    "매핑된 메서드를 찾지 못했습니다");
        }
        Set<String> visited = new LinkedHashSet<>();
        visited.add(cls + "#" + method.name());
        List<Node> children = callsFrom(ctx, vf, text, method, 1, visited, true);
        return new Node("controller", vf, method.nameOffset(), cls + "." + method.name() + "()", children,
                children.isEmpty() ? "메서드 안에서 Service·DAO 호출을 찾지 못했습니다" : null);
    }

    /** 그 메서드(와 그 메서드가 부르는 같은 클래스의 메서드)에서 부르는 Service·DAO 들. */
    private static List<Node> callsFrom(Ctx ctx, VirtualFile vf, String text, WsJavaText.Method method,
                                        int depth, Set<String> visited, boolean services) {
        if (depth > MAX_DEPTH) return List.of();
        String self = vf.getNameWithoutExtension();
        Map<String, String> types = WsJavaText.varTypes(text);
        List<WsJavaText.Method> bodies = new ArrayList<>();
        bodies.add(method);
        bodies.addAll(WsJavaText.localCallsIn(text, method));
        List<Node> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (WsJavaText.Method body : bodies) {
            for (WsJavaText.Call call : WsJavaText.callsIn(text, body.bodyStart(), body.bodyEnd(), types,
                    t -> !t.equals(self) && ((services && isService(t)) || isMapper(t)))) {
                String key = call.type() + "#" + call.method();
                if (!seen.add(key) || visited.contains(key)) continue;
                if (out.size() >= MAX_CHILDREN) return out;
                Set<String> next = new LinkedHashSet<>(visited);
                next.add(key);
                out.add(resolveCall(ctx, call, depth, next));
            }
        }
        return out;
    }

    private static Node resolveCall(Ctx ctx, WsJavaText.Call call, int depth, Set<String> visited) {
        String type = call.type();
        String label = type + "." + call.method() + "()";
        boolean mapper = isMapper(type);
        VirtualFile vf = ctx.classFile(type);
        String kind = mapper ? "mapper" : (type.endsWith("Impl") ? "serviceImpl" : "service");
        if (vf == null) return new Node(kind, null, 0, label, List.of(), "파일을 찾지 못했습니다: " + type + ".java");
        String text = ctx.text(vf);
        if (text == null) return new Node(kind, vf, 0, label, List.of(), "파일을 읽지 못했습니다");

        if (mapper) return mapperNode(ctx, vf, text, type, call.method(), depth, visited);

        if (WsJavaText.isInterface(text, type)) {
            int decl = WsJavaText.declarationOffset(text, call.method());
            VirtualFile impl = WsAutoLink.findImpl(ctx.project, vf);
            if (impl == null) {
                return new Node("service", vf, Math.max(decl, 0), label, List.of(), "구현 클래스를 찾지 못했습니다");
            }
            return new Node("service", vf, Math.max(decl, 0), label,
                    List.of(implNode(ctx, impl, call.method(), depth, visited)), null);
        }
        return implNode(ctx, vf, call.method(), depth, visited, kind);
    }

    private static Node implNode(Ctx ctx, VirtualFile impl, String methodName, int depth, Set<String> visited) {
        return implNode(ctx, impl, methodName, depth, visited, "serviceImpl");
    }

    private static Node implNode(Ctx ctx, VirtualFile impl, String methodName, int depth, Set<String> visited,
                                 String kind) {
        String cls = impl.getNameWithoutExtension();
        String label = cls + "." + methodName + "()";
        String text = ctx.text(impl);
        if (text == null) return new Node(kind, impl, 0, label, List.of(), "파일을 읽지 못했습니다");
        WsJavaText.Method m = WsJavaText.findMethod(text, methodName);
        if (m == null) return new Node(kind, impl, 0, label, List.of(), "메서드를 찾지 못했습니다");
        List<Node> children = callsFrom(ctx, impl, text, m, depth + 1, visited, true);
        return new Node(kind, impl, m.nameOffset(), label, children,
                children.isEmpty() ? "메서드 안에서 DAO·Mapper 호출을 찾지 못했습니다" : null);
    }

    private static Node mapperNode(Ctx ctx, VirtualFile vf, String text, String type, String methodName,
                                   int depth, Set<String> visited) {
        String label = type + "." + methodName + "()";
        if (WsJavaText.isInterface(text, type)) {
            // MyBatis Mapper 인터페이스: namespace = 인터페이스 전체 이름, id = 메서드 이름
            int decl = WsJavaText.declarationOffset(text, methodName);
            String pkg = WsJavaText.packageOf(text);
            String sqlId = (pkg.isEmpty() ? "" : pkg + ".") + type + "." + methodName;
            List<Node> sql = ctx.statements(sqlId);
            return new Node("mapper", vf, Math.max(decl, 0), label, sql,
                    sql.isEmpty() ? "매퍼 XML 에서 쿼리를 찾지 못했습니다: " + sqlId : null);
        }

        WsJavaText.Method m = WsJavaText.findMethod(text, methodName);
        if (m == null) return new Node("mapper", vf, 0, label, List.of(), "메서드를 찾지 못했습니다");
        Function<String, String> resolve = ctx.resolver(vf, text, type);
        List<WsJavaText.Method> bodies = new ArrayList<>();
        bodies.add(m);
        bodies.addAll(WsJavaText.localCallsIn(text, m));
        List<Node> children = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<String> missing = new ArrayList<>();
        for (WsJavaText.Method body : bodies) {
            for (WsJavaText.SqlCall call : WsJavaText.sqlCallsIn(text, body, resolve)) {
                if (!seen.add(call.sqlId())) continue;
                List<Node> sql = ctx.statements(call.sqlId());
                if (!sql.isEmpty()) {
                    for (Node n : sql) if (children.size() < MAX_CHILDREN) children.add(n);
                } else if (call.strict()) {
                    missing.add(call.sqlId());
                    children.add(new Node("mybatis", null, 0, call.sqlId(), List.of(), "매퍼 XML 에서 찾지 못했습니다"));
                }
            }
        }
        // DAO 가 다른 Mapper·DAO 에 넘기는 경우
        children.addAll(callsFrom(ctx, vf, text, m, depth + 1, visited, false));
        String note = null;
        if (children.isEmpty()) note = "쿼리 아이디를 읽지 못했습니다(식을 계산할 수 없음)";
        return new Node("mapper", vf, m.nameOffset(), label, children, note);
    }

    // ---------- 한 번 실행하는 동안의 캐시 ----------

    private static final class Ctx {
        final Project project;
        final Map<VirtualFile, String> texts = new HashMap<>();
        final Map<String, VirtualFile> classes = new HashMap<>();
        final Set<String> missingClasses = new java.util.HashSet<>();
        final Map<String, List<Node>> statements = new HashMap<>();

        Ctx(Project project) {
            this.project = project;
        }

        @Nullable String text(VirtualFile vf) {
            return texts.computeIfAbsent(vf, WsAutoLink::textOf);
        }

        @Nullable VirtualFile classFile(String simpleName) {
            if (missingClasses.contains(simpleName)) return null;
            VirtualFile vf = classes.get(simpleName);
            if (vf != null) return vf;
            vf = WsAutoLink.byClassName(project, simpleName);
            if (vf == null) missingClasses.add(simpleName);
            else classes.put(simpleName, vf);
            return vf;
        }

        /**
         * 이 파일 안에서 이름(상수·{@code X.CONST}·{@code X.class}·{@code name()})을 식으로 바꾸는 함수.
         * 이 파일 → 부모 클래스들(세 단계까지) → static import → 이름이 가리키는 다른 클래스 순서로 봅니다.
         * 다른 파일의 식은 그 파일 안에서 계산해 문자열 리터럴로 돌려줍니다(이름의 범위가 다르므로).
         */
        Function<String, String> resolver(VirtualFile vf, String text, String type) {
            return resolver(vf, text, type, 0);
        }

        private Function<String, String> resolver(VirtualFile vf, String text, String type, int depth) {
            Map<String, String> own = WsJavaText.stringExprs(text);
            Map<String, String> staticImports = staticImports(text);
            String superName = WsJavaText.superclassOf(text, type);
            Map<String, String> cache = new HashMap<>();
            return new Function<>() {
                @Override
                public String apply(String name) {
                    if (cache.containsKey(name)) return cache.get(name);
                    cache.put(name, null); // 순환 막기
                    String v = find(name);
                    cache.put(name, v);
                    return v;
                }

                private String find(String name) {
                    String expr = own.get(name);
                    if (expr != null) return expr;
                    if (name.endsWith(".class")) {
                        String cls = name.substring(0, name.length() - 6);
                        VirtualFile f = cls.equals(type) ? vf : classFile(cls);
                        String t = f == null ? null : text(f);
                        if (t == null) return null;
                        String pkg = WsJavaText.packageOf(t);
                        return quote((pkg.isEmpty() ? "" : pkg + ".") + cls);
                    }
                    int dot = name.indexOf('.');
                    if (dot > 0 && !name.endsWith("()")) {
                        String cls = name.substring(0, dot), member = name.substring(dot + 1);
                        if (cls.equals(type)) return own.get(member);
                        return foreign(cls, member);
                    }
                    if (superName != null && depth < 3) {
                        String v = foreign(superName, name);
                        if (v != null) return v;
                    }
                    String importedFrom = staticImports.get(name);
                    if (importedFrom == null) importedFrom = staticImports.get("*");
                    return importedFrom == null ? null : foreign(importedFrom, name);
                }

                private String foreign(String cls, String member) {
                    if (depth >= 4) return null; // 클래스끼리 서로 가리키는 상수
                    VirtualFile f = classFile(cls);
                    String t = f == null ? null : text(f);
                    if (t == null) return null;
                    Function<String, String> theirs = resolver(f, t, cls, depth + 1);
                    String expr = theirs.apply(member);
                    if (expr == null) return null;
                    String value = WsJavaText.eval(expr, theirs);
                    return value == null ? null : quote(value);
                }
            };
        }

        /** {@code import static a.b.Names.NS;} → NS → Names. {@code .*} 는 "*" 로. */
        private static Map<String, String> staticImports(String text) {
            Map<String, String> out = new LinkedHashMap<>();
            Matcher m = Pattern.compile("import\\s+static\\s+[\\w.]*?([A-Z][\\w$]*)\\.(\\*|[\\w$]+)\\s*;")
                    .matcher(WsJavaText.stripComments(text));
            while (m.find()) out.putIfAbsent(m.group(2), m.group(1));
            return out;
        }

        private static String quote(String v) {
            return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }

        /** 쿼리 문자열이 가리키는 매퍼 XML 의 쿼리들. 가장 확실한 것만 돌려줍니다. */
        List<Node> statements(String sqlId) {
            return statements.computeIfAbsent(sqlId, this::findStatements);
        }

        private List<Node> findStatements(String sqlId) {
            String[] parts = WsJavaText.splitSqlId(sqlId);
            String ns = parts[0], id = parts[1];
            Set<String> words = new LinkedHashSet<>();
            words.add(id);
            if (ns != null) words.add(ns.substring(ns.lastIndexOf('.') + 1));
            List<VirtualFile> pool = new ArrayList<>(WsAutoLink.byWords(project, words));
            int best = 0;
            List<Node> out = new ArrayList<>();
            for (VirtualFile vf : pool) {
                if (!"xml".equalsIgnoreCase(vf.getExtension())) continue;
                String xml = text(vf);
                if (xml == null || !WsJavaText.isMapperXml(xml)) continue;
                int[] hit = WsJavaText.match(xml, sqlId);
                if (hit == null || hit[1] < best) continue;
                if (hit[1] > best) {
                    best = hit[1];
                    out.clear();
                }
                String xmlNs = WsJavaText.namespaceOf(xml);
                String label = (xmlNs == null || xmlNs.isEmpty() ? "" : xmlNs + ".") + id + "  (" + vf.getName() + ")";
                out.add(new Node("mybatis", vf, hit[0], label, List.of(), null));
                if (out.size() >= 5) break;
            }
            return out;
        }
    }

    // ---------- 모으기 ----------

    /** 흐름에 나온 파일을 종류별로(나온 순서, 중복 없이). */
    public static @NotNull Map<String, List<VirtualFile>> filesByKind(@NotNull List<Flow> flows) {
        Map<String, List<VirtualFile>> out = new LinkedHashMap<>();
        for (String kind : List.of("controller", "service", "serviceImpl", "mapper", "mybatis")) {
            out.put(kind, new ArrayList<>());
        }
        for (Flow f : flows) for (Node n : f.roots()) collect(n, out);
        out.values().removeIf(List::isEmpty);
        return out;
    }

    private static void collect(Node n, Map<String, List<VirtualFile>> out) {
        if (n.file() != null) {
            List<VirtualFile> list = out.computeIfAbsent(n.kind(), k -> new ArrayList<>());
            if (!list.contains(n.file())) list.add(n.file());
        }
        for (Node c : n.children()) collect(c, out);
    }
}
