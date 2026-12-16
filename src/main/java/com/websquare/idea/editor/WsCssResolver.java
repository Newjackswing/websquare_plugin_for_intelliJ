package com.websquare.idea.editor;

import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.websquare.idea.WsSettings;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 화면에 적용할 CSS 를 찾습니다. 탐색 순서는 WebSquare 프로젝트 관례를 따릅니다.
 *  1) 화면 XML 의 &lt;?xml-stylesheet href="..."?&gt;
 *  2) 프로젝트의 websquare/config.xml 에 지정된 기본 스킨
 *  3) websquare/_websquare_/skin 아래, 없으면 websquare/skin 아래의 css
 */
public final class WsCssResolver {

    private static final Pattern STYLESHEET =
            Pattern.compile("<\\?xml-stylesheet[^>]*href\\s*=\\s*[\"']([^\"']+)[\"']",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern SKIN_IN_CONFIG =
            Pattern.compile("(?:defaultSkin|skin)\\s*=\\s*[\"']([^\"']+)[\"']",
                    Pattern.CASE_INSENSITIVE);

    private WsCssResolver() {
    }

    /**
     * 화면에 적용할 css 파일 목록(존재하는 것만).
     *
     * 폴더를 재귀로 뒤지고 파일을 읽으므로 호출마다 하면 안 됩니다.
     * 자동완성이 글자마다 부르면 그때마다 디스크를 뒤져 IDE 가 멈춥니다.
     * 화면 경로 + 설정값으로 캐시하고, 설정이 바뀌거나 메타 다시 읽기를 하면 버립니다.
     */
    public static List<VirtualFile> resolve(@NotNull VirtualFile screenXml) {
        String key = screenXml.getPath();
        String settings = String.valueOf(WsSettings.getInstance().cssPath) + '|'
                + WsSettings.getInstance().studioPath;
        Resolved cached = RESOLVED.get(key);
        if (cached != null && cached.settings.equals(settings) && cached.valid()) {
            return cached.files;
        }
        List<VirtualFile> files = doResolve(screenXml);
        RESOLVED.put(key, new Resolved(settings, files));
        return files;
    }

    /** 캐시를 버립니다. 설정을 바꾸거나 메타를 다시 읽을 때 부릅니다. */
    public static void clearCache() {
        RESOLVED.clear();
    }

    private record Resolved(String settings, List<VirtualFile> files) {
        boolean valid() {
            for (VirtualFile f : files) {
                if (!f.isValid()) return false;
            }
            return true;
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Resolved> RESOLVED =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static List<VirtualFile> doResolve(@NotNull VirtualFile screenXml) {
        List<VirtualFile> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        // 0) 설정에서 CSS/스킨 폴더를 직접 지정했으면 그것을 먼저 씁니다.
        String configured = WsSettings.getInstance().cssPath;
        if (configured != null && !configured.isBlank()) {
            // 새로고침은 하지 않습니다. 폐쇄망·네트워크 드라이브에서 오래 걸립니다.
            VirtualFile dir = LocalFileSystem.getInstance()
                    .findFileByPath(configured.replace('\\', '/'));
            collectCssRecursive(dir, out, seen, 0);
        }

        VirtualFile wsRoot = findWebSquareRoot(screenXml);

        // 1) xml-stylesheet
        String head = readHead(screenXml, 16384);
        Matcher m = STYLESHEET.matcher(head);
        while (m.find()) {
            VirtualFile f = resolveHref(screenXml, wsRoot, m.group(1));
            if (f != null && seen.add(f.getPath())) out.add(f);
        }

        // 2) config.xml 의 스킨
        if (wsRoot != null) {
            VirtualFile cfg = wsRoot.findChild("config.xml");
            if (cfg != null) {
                String cfgText = readHead(cfg, 65536);
                Matcher s = SKIN_IN_CONFIG.matcher(cfgText);
                while (s.find()) {
                    collectSkinCss(wsRoot, s.group(1), out, seen);
                }
            }
            // 3) 관례 경로
            if (out.isEmpty()) {
                collectSkinCss(wsRoot, null, out, seen);
            }
        }

        // 4) 그래도 없으면 화면 파일에서 위로 올라가며 css 폴더를 찾습니다.
        if (out.isEmpty()) {
            VirtualFile cur = screenXml.getParent();
            for (int i = 0; i < 6 && cur != null && out.isEmpty(); i++, cur = cur.getParent()) {
                for (String name : new String[]{"css", "style", "styles", "skin"}) {
                    VirtualFile dir = cur.findChild(name);
                    if (dir != null && dir.isDirectory()) {
                        collectCssRecursive(dir, out, seen, 0);
                    }
                }
            }
        }
        return out;
    }

    /** 어떤 CSS 를 적용했는지 Design 탭에 보여주기 위한 요약. */
    public static String summary(@NotNull List<VirtualFile> css) {
        if (css.isEmpty()) return "CSS 를 찾지 못했습니다 (설정에서 CSS/스킨 폴더 지정)";
        long bytes = 0;
        for (VirtualFile f : css) bytes += f.getLength();
        return "CSS " + css.size() + "개 적용 (" + (bytes / 1024) + "KB) — "
                + css.get(0).getName() + (css.size() > 1 ? " 외" : "");
    }

    private static void collectSkinCss(@NotNull VirtualFile wsRoot, @Nullable String skinName,
                                       List<VirtualFile> out, Set<String> seen) {
        List<VirtualFile> bases = new ArrayList<>();
        VirtualFile inner = wsRoot.findFileByRelativePath("_websquare_/skin");
        if (inner != null) bases.add(inner);
        VirtualFile plain = wsRoot.findChild("skin");
        if (plain != null) bases.add(plain);

        for (VirtualFile base : bases) {
            VirtualFile dir = skinName != null ? base.findFileByRelativePath(skinName) : base;
            if (dir == null) dir = base;
            collectCssRecursive(dir, out, seen, 0);
            if (!out.isEmpty()) return;
        }
    }

    private static void collectCssRecursive(@Nullable VirtualFile dir, List<VirtualFile> out,
                                            Set<String> seen, int depth) {
        if (dir == null || depth > 3 || !dir.isDirectory()) return;
        for (VirtualFile c : dir.getChildren()) {
            if (c.isDirectory()) {
                collectCssRecursive(c, out, seen, depth + 1);
            } else if ("css".equalsIgnoreCase(c.getExtension()) && seen.add(c.getPath())) {
                out.add(c);
            }
        }
    }

    /** 화면 파일에서 위로 올라가며 websquare 폴더를 찾습니다. */
    public static @Nullable VirtualFile findWebSquareRoot(@NotNull VirtualFile from) {
        VirtualFile cur = from.getParent();
        for (int i = 0; i < 12 && cur != null; i++, cur = cur.getParent()) {
            VirtualFile cand = cur.findChild("websquare");
            if (cand != null && cand.isDirectory()) return cand;
            if ("websquare".equals(cur.getName()) && cur.isDirectory()) return cur;
        }
        return null;
    }

    private static @Nullable VirtualFile resolveHref(@NotNull VirtualFile screenXml,
                                                     @Nullable VirtualFile wsRoot,
                                                     @NotNull String href) {
        String h = href.trim();
        if (h.startsWith("http://") || h.startsWith("https://") || h.startsWith("//")) return null;
        while (h.startsWith("/")) h = h.substring(1);
        VirtualFile p = screenXml.getParent();
        if (p != null) {
            VirtualFile f = p.findFileByRelativePath(href.startsWith("/") ? h : href);
            if (f != null && !f.isDirectory()) return f;
        }
        if (wsRoot != null) {
            VirtualFile f = wsRoot.findFileByRelativePath(h);
            if (f != null && !f.isDirectory()) return f;
            VirtualFile up = wsRoot.getParent();
            if (up != null) {
                f = up.findFileByRelativePath(h);
                if (f != null && !f.isDirectory()) return f;
            }
        }
        return null;
    }

    private static String readHead(@NotNull VirtualFile f, int max) {
        try {
            byte[] b = f.contentsToByteArray();
            return new String(b, 0, Math.min(b.length, max), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** css 텍스트에서 클래스 이름을 뽑습니다. class 속성 자동완성에 씁니다. */
    public static Set<String> classNames(@NotNull VirtualFile css) {
        Set<String> out = new LinkedHashSet<>();
        String text = readHead(css, 1 << 20);
        Matcher m = Pattern.compile("\\.(-?[_a-zA-Z][_a-zA-Z0-9-]*)").matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }
}
