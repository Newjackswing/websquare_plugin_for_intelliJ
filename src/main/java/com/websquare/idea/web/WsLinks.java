package com.websquare.idea.web;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.FilenameIndex;
import com.websquare.idea.js.Json;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 화면 XML 에 붙이는 서버 쪽 파일(Controller·Service·Mapper·MyBatis).
 *
 * 탭 목록은 모든 화면이 함께 쓰고, 어떤 파일을 붙였는지는 화면마다 따로입니다.
 * ForWebsquare5 의 모델과 같은 구조입니다.
 *
 * <ul>
 *   <li>탭 목록·숨긴 탭: IDE 전역({@link WsViewStore}). 모든 프로젝트가 함께 씁니다.</li>
 *   <li>화면별 연결: 프로젝트마다({@link WsLinkStore}), 프로젝트 폴더 기준 상대경로.
 *       바깥에 있는 파일만 절대경로로 둡니다. 밖으로 내주는 경로는 늘 절대경로입니다.</li>
 * </ul>
 */
public final class WsLinks {

    public record Tab(String id, String label) {
    }

    /** 지울 수 없는 기본 탭. */
    public static final List<Tab> DEFAULT_TABS = List.of(
            new Tab("controller", "Controller"),
            new Tab("service", "Service"),
            new Tab("serviceImpl", "ServiceImpl"),
            new Tab("mapper", "Mapper"),
            new Tab("mybatis", "Mybatis"));

    private static final List<String> EXTS =
            List.of(".java", ".xml", ".html", ".htm", ".css", ".js", ".sql");

    private static final String TABS_KEY = "linkTabs";

    private WsLinks() {
    }

    // ---------- 탭 목록 ----------

    public static @NotNull List<Tab> tabs() {
        String json = WsViewStore.getInstance().get(TABS_KEY);
        if (json == null || json.isBlank()) return DEFAULT_TABS;
        try {
            List<Object> raw = Json.asList(Json.parse(json));
            if (raw == null) return DEFAULT_TABS;
            List<Tab> out = new ArrayList<>(raw.size());
            for (Object o : raw) {
                Map<String, Object> m = Json.asMap(o);
                String id = m == null ? null : Json.asString(m.get("id"));
                String label = m == null ? null : Json.asString(m.get("label"));
                if (id != null && !id.isBlank() && label != null && !label.isBlank()) {
                    out.add(new Tab(id, label));
                }
            }
            return out.isEmpty() ? DEFAULT_TABS : out;
        } catch (Exception e) {
            return DEFAULT_TABS;
        }
    }

    public static void setTabs(@NotNull List<Tab> tabs) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < tabs.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(WsJson.str(tabs.get(i).id()))
                    .append(",\"label\":").append(WsJson.str(tabs.get(i).label())).append('}');
        }
        WsViewStore.getInstance().put(TABS_KEY, sb.append(']').toString());
    }

    /**
     * 자동 연결이 찾은 종류({@code controller} 등)를 <b>실제로 있는 탭</b>에
     * 맞춥니다.
     *
     * 탭 목록은 사용자가 추가·삭제·이름변경할 수 있고, 그러면 저장소에 목록이
     * 덮여 기본 id 가 사라질 수 있습니다. 그 상태에서 기본 id 로 저장하면
     * 저장은 되는데 어느 탭에도 안 보입니다. id 가 맞는 탭이 없으면 이름으로
     * 찾고, 그래도 없으면 탭을 만듭니다.
     */
    public static @NotNull String tabIdFor(@NotNull String kindId) {
        List<Tab> now = tabs();
        for (Tab t : now) {
            if (t.id().equals(kindId)) return t.id();
        }
        String label = defaultLabel(kindId);
        for (Tab t : now) {
            if (t.label().equalsIgnoreCase(label) || t.label().equalsIgnoreCase(kindId)) {
                return t.id();
            }
        }
        List<Tab> next = new ArrayList<>(now);
        next.add(new Tab(kindId, label));
        setTabs(next);
        return kindId;
    }

    private static @NotNull String defaultLabel(@NotNull String kindId) {
        for (Tab t : DEFAULT_TABS) {
            if (t.id().equals(kindId)) return t.label();
        }
        return kindId;
    }

    /** 무엇이 어떻게 저장돼 있는지. 안 보이는 연결을 따질 때 씁니다. */
    public static @NotNull String dump(@NotNull Project project, @NotNull String screenPath) {
        migrate(project, screenPath);
        StringBuilder sb = new StringBuilder();
        sb.append("화면: ").append(screenPath).append('\n');
        sb.append("저장 이름: ").append(toStored(project, screenPath)).append('\n');
        sb.append("탭 목록(").append(tabs().size()).append("):\n");
        for (Tab t : tabs()) {
            sb.append("  id=").append(t.id()).append(" label=").append(t.label())
                    .append(" 보임=").append(tabVisible(t.id())).append('\n');
        }
        sb.append("숨긴 탭: ").append(hiddenTabs()).append('\n');
        String self = "|" + toStored(project, screenPath);
        sb.append("프로젝트 저장소의 이 화면 항목\n");
        for (Map.Entry<String, String> e : WsLinkStore.getInstance(project).all().entrySet()) {
            if (e.getKey().endsWith(self)) {
                sb.append("  ").append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
            }
        }
        sb.append("이 화면의 종류별 연결\n");
        for (Tab t : tabs()) {
            sb.append("  ").append(t.id()).append(" -> ")
                    .append(linkedPaths(project, screenPath, t.id())).append('\n');
        }
        return sb.toString();
    }

    /** 지금 탭들과 겹치지 않는 새 id. */
    public static @NotNull String newTabId(@NotNull List<Tab> tabs) {
        int n = 1;
        while (true) {
            String id = "tab" + n;
            boolean taken = tabs.stream().anyMatch(t -> t.id().equals(id));
            if (!taken) return id;
            n++;
        }
    }

    /** 탭 이름으로 쓸 수 없으면 이유, 되면 null. */
    public static @Nullable String tabNameProblem(@NotNull String input, @NotNull List<Tab> tabs,
                                                  @Nullable String exceptId) {
        String name = input.trim();
        if (name.isEmpty()) return "탭 이름을 입력해 주세요.";
        if (name.length() > 30) return "탭 이름은 30자까지입니다.";
        for (String fixed : List.of("Design", "Info", "Script", "Source")) {
            if (fixed.equalsIgnoreCase(name)) return "이미 있는 탭 이름입니다: " + name;
        }
        for (Tab t : tabs) {
            if (!t.id().equals(exceptId) && t.label().equalsIgnoreCase(name)) {
                return "이미 있는 탭 이름입니다: " + name;
            }
        }
        return null;
    }

    // ---------- 화면별 연결 ----------

    private static final String LINK = "link:";
    private static final String AUTO_TRIED = "autolink|";
    private static final String AUTO_SIG = "autoSig|";
    private static final String AUTO_ADDED = "autoAdded|";
    private static final String MIGRATED = "migrated|";

    private static String key(@NotNull Project project, @NotNull String screenPath, @NotNull String tabId) {
        return LINK + tabId + "|" + toStored(project, screenPath);
    }

    // ---------- 경로 ----------

    private static @Nullable String baseOf(@NotNull Project project) {
        VirtualFile base = ProjectUtil.guessProjectDir(project);
        return base == null ? null : base.getPath();
    }

    /** 저장할 꼴: 프로젝트 폴더 안이면 상대경로, 밖이면 절대경로(구분자는 늘 '/'). */
    public static @NotNull String toStored(@NotNull Project project, @NotNull String absolutePath) {
        String path = absolutePath.replace('\\', '/');
        String base = baseOf(project);
        if (base != null && path.startsWith(base + "/")) return path.substring(base.length() + 1);
        return path;
    }

    /** 저장된 꼴을 절대경로로. 예전 판이 담은 절대경로도 그대로 받습니다. */
    public static @NotNull String toAbsolute(@NotNull Project project, @NotNull String stored) {
        String path = stored.replace('\\', '/');
        if (isAbsolute(path)) return path;
        String base = baseOf(project);
        return base == null ? path : base + "/" + path;
    }

    static boolean isAbsolute(@NotNull String path) {
        return path.startsWith("/") || path.matches("^[A-Za-z]:/.*");
    }

    /**
     * 예전 판(IDE 전역, 절대경로)에 담긴 이 화면의 연결을 프로젝트 저장소로 옮깁니다.
     * 화면마다 한 번만 합니다. 원래 것은 지우지 않습니다(예전 판으로 되돌려도 남게).
     * 옮겼다는 표시를 따로 두어, 여기서 연결을 끊은 뒤에 예전 값이 되살아나지 않게 합니다.
     */
    static void migrate(@NotNull Project project, @NotNull String screenPath) {
        WsLinkStore store = WsLinkStore.getInstance(project);
        String rel = toStored(project, screenPath);
        if (store.get(MIGRATED + rel) != null) return;
        String suffix = "|" + screenPath;
        for (Map.Entry<String, String> e : WsViewStore.getInstance().all().entrySet()) {
            String k = e.getKey();
            if (k.startsWith(LINK) && k.endsWith(suffix)) {
                String tabId = k.substring(LINK.length(), k.length() - suffix.length());
                List<String> paths = parsePaths(e.getValue());
                if (!paths.isEmpty() && store.get(LINK + tabId + "|" + rel) == null) {
                    List<String> stored = new ArrayList<>();
                    for (String p : paths) stored.add(toStored(project, p));
                    store.put(LINK + tabId + "|" + rel, jsonList(stored));
                }
            } else if (k.equals(AUTO_TRIED + screenPath)) {
                store.put(AUTO_TRIED + rel, "true");
            }
        }
        store.put(MIGRATED + rel, "true");
    }

    /**
     * 이 화면에 그 탭으로 붙인 파일들.
     *
     * 한 화면이 컨트롤러·서비스·매퍼를 여러 개 쓰는 일이 흔해서 목록으로 둡니다.
     * 예전 판이 한 개만 저장해 둔 경우(문자열)도 읽습니다.
     */
    public static @NotNull List<String> linkedPaths(@NotNull Project project, @NotNull String screenPath,
                                                    @NotNull String tabId) {
        migrate(project, screenPath);
        List<String> out = new ArrayList<>();
        for (String p : parsePaths(WsLinkStore.getInstance(project).get(key(project, screenPath, tabId)))) {
            String abs = toAbsolute(project, p);
            if (!out.contains(abs)) out.add(abs);
        }
        return out;
    }

    /** 저장된 JSON(목록 또는 예전 판의 문자열 하나)을 경로 목록으로. */
    private static @NotNull List<String> parsePaths(@Nullable String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            Object parsed = Json.parse(json);
            String single = Json.asString(parsed);
            if (single != null) return List.of(single);
            List<Object> raw = Json.asList(parsed);
            if (raw == null) return List.of();
            List<String> out = new ArrayList<>(raw.size());
            for (Object o : raw) {
                String p = Json.asString(o);
                if (p != null && !p.isBlank()) out.add(p);
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** paths 는 절대경로. 저장할 때 상대경로로 바꿉니다. */
    private static void setPaths(@NotNull Project project, @NotNull String screenPath, @NotNull String tabId,
                                 @NotNull List<String> paths) {
        WsLinkStore store = WsLinkStore.getInstance(project);
        if (paths.isEmpty()) {
            store.put(key(project, screenPath, tabId), null);
            return;
        }
        List<String> stored = new ArrayList<>();
        for (String p : paths) stored.add(toStored(project, p));
        store.put(key(project, screenPath, tabId), jsonList(stored));
    }

    private static @NotNull String jsonList(@NotNull java.util.Collection<String> items) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (String item : items) {
            if (!first) sb.append(',');
            first = false;
            sb.append(WsJson.str(item));
        }
        return sb.append(']').toString();
    }

    /** 같은 파일은 다시 붙이지 않습니다. path 는 절대경로. */
    public static void addLink(@NotNull Project project, @NotNull String screenPath, @NotNull String tabId,
                               @NotNull String path) {
        List<String> paths = new ArrayList<>(linkedPaths(project, screenPath, tabId));
        String abs = path.replace('\\', '/');
        if (!paths.contains(abs)) paths.add(abs);
        setPaths(project, screenPath, tabId, paths);
    }

    public static void removeLink(@NotNull Project project, @NotNull String screenPath, @NotNull String tabId,
                                  @NotNull String path) {
        List<String> paths = new ArrayList<>(linkedPaths(project, screenPath, tabId));
        paths.remove(path.replace('\\', '/'));
        setPaths(project, screenPath, tabId, paths);
        forgetAutoAdded(project, screenPath, tabId, path);
    }

    /** 그 탭의 연결을 모두 해제합니다. */
    public static void unlink(@NotNull Project project, @NotNull String screenPath, @NotNull String tabId) {
        migrate(project, screenPath);
        WsLinkStore.getInstance(project).put(key(project, screenPath, tabId), null);
    }

    /** 연결할 수 없는 파일이면 이유, 되면 null. */
    public static @Nullable String linkProblem(@NotNull VirtualFile file, @NotNull Project project) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        boolean ok = EXTS.stream().anyMatch(name::endsWith);
        if (!ok) return String.join("·", EXTS) + " 파일만 연결할 수 있습니다.";
        boolean inProject = ReadAction.compute(() ->
                ProjectFileIndex.getInstance(project).isInContent(file));
        return inProject ? null : "프로젝트 안의 파일만 연결할 수 있습니다.";
    }

    private static final String HIDDEN_KEY = "linkTabHidden";

    /** 탭으로 보여 주지 않는 종류. 자동 연결이 많이 붙였을 때 줄이려는 용도입니다. */
    public static @NotNull Set<String> hiddenTabs() {
        String json = WsViewStore.getInstance().get(HIDDEN_KEY);
        if (json == null || json.isBlank()) return Set.of();
        try {
            List<Object> raw = Json.asList(Json.parse(json));
            if (raw == null) return Set.of();
            Set<String> out = new LinkedHashSet<>();
            for (Object o : raw) {
                String id = Json.asString(o);
                if (id != null && !id.isBlank()) out.add(id);
            }
            return out;
        } catch (Exception e) {
            return Set.of();
        }
    }

    public static boolean tabVisible(@NotNull String tabId) {
        return !hiddenTabs().contains(tabId);
    }

    public static void setTabVisible(@NotNull String tabId, boolean visible) {
        Set<String> hidden = new LinkedHashSet<>(hiddenTabs());
        if (visible) hidden.remove(tabId);
        else hidden.add(tabId);
        if (hidden.isEmpty()) {
            WsViewStore.getInstance().put(HIDDEN_KEY, null);
            return;
        }
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (String id : hidden) {
            if (!first) sb.append(',');
            first = false;
            sb.append(WsJson.str(id));
        }
        WsViewStore.getInstance().put(HIDDEN_KEY, sb.append(']').toString());
    }

    /** 이 화면에 붙인 파일이 하나라도 있는지. */
    public static boolean hasAnyLink(@NotNull Project project, @NotNull String screenPath) {
        for (Tab t : tabs()) {
            if (!linkedPaths(project, screenPath, t.id()).isEmpty()) return true;
        }
        return false;
    }

    /** 자동 연결을 이미 시도했는지. */
    public static boolean autoTried(@NotNull Project project, @NotNull String screenPath) {
        migrate(project, screenPath);
        return WsLinkStore.getInstance(project).get(AUTO_TRIED + toStored(project, screenPath)) != null;
    }

    /**
     * 자동 연결을 했다고 기억합니다. 그때 화면의 Submission action 목록(signature)도 같이 둡니다.
     * 나중에 목록이 바뀌면 "다시 찾기" 를 권합니다.
     */
    public static void markAutoTried(@NotNull Project project, @NotNull String screenPath,
                                     @NotNull String signature) {
        WsLinkStore store = WsLinkStore.getInstance(project);
        String rel = toStored(project, screenPath);
        store.put(AUTO_TRIED + rel, "true");
        store.put(AUTO_SIG + rel, signature);
    }

    /** 마지막 자동 연결 때의 Submission action 목록. 기록이 없으면 null(예전 판이 연결한 것). */
    public static @Nullable String autoSignature(@NotNull Project project, @NotNull String screenPath) {
        return WsLinkStore.getInstance(project).get(AUTO_SIG + toStored(project, screenPath));
    }

    /** 자동 연결이 붙인 것들({@code tabId|절대경로}). 다시 찾을 때 "이제 안 쓰는 것" 을 가립니다. */
    public static @NotNull Set<String> autoAdded(@NotNull Project project, @NotNull String screenPath) {
        Set<String> out = new LinkedHashSet<>();
        for (String item : parsePaths(WsLinkStore.getInstance(project).get(AUTO_ADDED + toStored(project, screenPath)))) {
            int bar = item.indexOf('|');
            if (bar > 0) out.add(item.substring(0, bar + 1) + toAbsolute(project, item.substring(bar + 1)));
        }
        return out;
    }

    public static void setAutoAdded(@NotNull Project project, @NotNull String screenPath, @NotNull Set<String> items) {
        List<String> stored = new ArrayList<>();
        for (String item : items) {
            int bar = item.indexOf('|');
            if (bar > 0) stored.add(item.substring(0, bar + 1) + toStored(project, item.substring(bar + 1)));
        }
        WsLinkStore.getInstance(project).put(AUTO_ADDED + toStored(project, screenPath),
                stored.isEmpty() ? null : jsonList(stored));
    }

    private static void forgetAutoAdded(@NotNull Project project, @NotNull String screenPath,
                                        @NotNull String tabId, @NotNull String path) {
        Set<String> items = autoAdded(project, screenPath);
        if (items.remove(tabId + "|" + path.replace('\\', '/'))) setAutoAdded(project, screenPath, items);
    }

    // ---------- 후보 찾기 ----------

    /**
     * 화면 이름에서 짐작한 연결 후보.
     *
     * 이름을 만들어 <b>인덱스로 정확히</b> 찾습니다. {@code userList.xml} 이면
     * {@code UserListController.java}, {@code UserListMapper.xml} 같은 이름을
     * 몇 개 만들어 조회합니다.
     *
     * 전에는 프로젝트의 모든 java·xml 을 훑어 이름이 닮은 것을 걸렀습니다.
     * 종류마다 두 번씩 훑으니 큰 프로젝트에서는 읽기 잠금을 오래 쥐고 있어
     * IDE 가 멈췄습니다. 조회는 몇 밀리초로 끝납니다.
     */
    public static @NotNull List<VirtualFile> candidates(@NotNull Project project,
                                                        @NotNull VirtualFile screen,
                                                        @NotNull String tabId) {
        String base = screen.getNameWithoutExtension();
        if (base.isBlank()) return List.of();
        String upper = Character.toUpperCase(base.charAt(0)) + base.substring(1);
        String lower = Character.toLowerCase(base.charAt(0)) + base.substring(1);

        // 종류에 맞는 접미사를 먼저, 그다음 흔한 것들.
        List<String> suffixes = switch (tabId) {
            case "controller" -> List.of("Controller", "Ctrl");
            case "service" -> List.of("Service", "Svc");
            case "serviceImpl" -> List.of("ServiceImpl", "Impl");
            case "mapper" -> List.of("Mapper", "DAO", "Dao", "Repository");
            case "mybatis" -> List.of("Mapper", "SQL", "_SQL", "");
            default -> List.of("", "Controller", "Service", "ServiceImpl", "Mapper");
        };
        List<String> exts = "mybatis".equals(tabId) ? List.of("xml", "java") : List.of("java", "xml");

        Set<VirtualFile> out = new LinkedHashSet<>();
        for (String suffix : suffixes) {
            for (String stem : List.of(upper + suffix, lower + suffix)) {
                for (String ext : exts) {
                    for (VirtualFile f : byName(project, stem + "." + ext)) {
                        if (!f.equals(screen)) out.add(f);
                    }
                }
            }
            if (out.size() >= 8) break;
        }
        return new ArrayList<>(out);
    }

    private static @NotNull List<VirtualFile> byName(@NotNull Project project, @NotNull String name) {
        try {
            return ReadAction.compute(() -> new ArrayList<>(FilenameIndex.getVirtualFilesByName(
                    name, GlobalSearchScope.projectScope(project))));
        } catch (Exception e) {
            return List.of();
        }
    }
}
