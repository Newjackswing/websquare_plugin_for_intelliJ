package com.websquare.idea.web;

import com.intellij.ide.BrowserUtil;
import com.intellij.ide.DataManager;
import com.intellij.ide.ui.LafManagerListener;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.editor.colors.EditorColorsListener;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.jcef.JBCefApp;
import com.intellij.ui.jcef.JBCefBrowser;
import com.intellij.ui.jcef.JBCefBrowserBase;
import com.intellij.ui.jcef.JBCefJSQuery;
import com.intellij.util.Alarm;
import com.intellij.util.messages.MessageBusConnection;
import com.websquare.idea.WsConfigurable;
import com.websquare.idea.editor.WsCssResolver;
import com.websquare.idea.js.Json;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefLoadHandlerAdapter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import com.intellij.openapi.editor.ex.EditorSettingsExternalizable;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ForWebsquare5(MIT) 의 웹뷰를 IntelliJ 안에서 띄우는 패널.
 *
 * 그 확장의 웹뷰는 VS Code API 를 acquireVsCodeApi() 하나로만 씁니다.
 * 그래서 UI 코드는 손대지 않고, 바깥에서 주고받는 메시지만 채우면 같은 화면이 나옵니다.
 *
 * 파일을 읽어야 아는 것(컴포넌트 정의·CSS·하위 화면·이미지)은 같은 페이지에서 도는
 * 호스트 번들(host.js)이 원본 로직 그대로 처리합니다. 자바는 편집기 문서와
 * IDE 쪽 동작만 맡습니다.
 */
public final class WsDesignerPanel implements Disposable {

    private static final Logger LOG = Logger.getInstance(WsDesignerPanel.class);

    private final Project project;
    private final VirtualFile file;
    private final @Nullable Document document;
    private final JBPanel<?> root = new JBPanel<>(new BorderLayout());
    private final Alarm alarm;
    /** 떠 있는 팝업 창(모달, 하나만). JCEF 스레드에서도 읽습니다. */
    private volatile @Nullable WsPopupWindow activePopup;

    /** 웹뷰가 "이건 IDE 가 되돌려야 한다" 고 알려 올 때 부릅니다. */
    private @Nullable java.util.function.Consumer<Boolean> ideUndo;

    private @Nullable JBCefBrowser browser;
    private @Nullable JBCefJSQuery query;
    private volatile boolean bridgeReady = false;
    private long sentVersion = -1;
    /** 지금 이 탭이 보이는지. 안 보일 때는 웹뷰를 다시 그리지 않습니다. */
    private boolean active = true;

    public WsDesignerPanel(@NotNull Project project, @NotNull VirtualFile file,
                           @Nullable Document document) {
        this.project = project;
        this.file = file;
        this.document = document;
        this.alarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD, this);

        WsWebServer server = WsWebServer.getInstance();
        if (!JBCefApp.isSupported() || !server.isRunning() || document == null) {
            root.add(message(!JBCefApp.isSupported()
                            ? "이 런타임에서는 내장 브라우저(JCEF)를 쓸 수 없습니다."
                            + " JetBrains Runtime 으로 실행하십시오."
                            : document == null ? "문서를 열 수 없습니다."
                            : "웹뷰 서버를 띄우지 못했습니다. 로그를 확인하십시오."),
                    BorderLayout.CENTER);
            return;
        }

        allowRoots(server);

        JBCefBrowser b = new JBCefBrowser();
        browser = b;
        Disposer.register(this, b);

        JBCefJSQuery q = JBCefJSQuery.create((JBCefBrowserBase) b);
        query = q;
        Disposer.register(this, q);
        // 팝업 창(모달)이 떠 있으면 그 모달 상태로 돌립니다. 아니면 팝업에서 한 편집이
        // 창이 닫힐 때까지 멈춰 팝업이 답(popupAck)을 영영 못 받습니다.
        q.addHandler(payload -> {
            WsPopupWindow p = activePopup;
            ModalityState ms = p == null ? null : p.modality();
            if (ms != null) {
                ApplicationManager.getApplication().invokeLater(() -> onMessage(payload), ms);
            } else {
                ApplicationManager.getApplication().invokeLater(() -> onMessage(payload));
            }
            return null;
        });

        b.getJBCefClient().addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadEnd(CefBrowser cb, CefFrame frame, int httpStatusCode) {
                ApplicationManager.getApplication().invokeLater(WsDesignerPanel.this::onLoaded);
            }
        }, b.getCefBrowser());

        document.addDocumentListener(new DocumentListener() {
            @Override
            public void documentChanged(@NotNull DocumentEvent event) {
                if (!active) return;
                alarm.cancelAllRequests();
                // 밖에서 바뀐 것(Source 탭 입력, IDE 되돌리기)을 웹뷰에 반영합니다.
                // 되돌리기가 바로 보여야 하므로 짧게 묶습니다.
                // 읽고 웹뷰로 보내기만 합니다. 팝업 창(모달)이 떠 있어도 돌아야 팝업이 바뀐 문서를 받습니다.
                alarm.addRequest(() -> sendDocument(false), 80, ModalityState.any());
            }
        }, this);

        // IDE 테마·에디터 색을 바꾸면 웹뷰 색도 따라갑니다.
        MessageBusConnection bus = ApplicationManager.getApplication().getMessageBus().connect(this);
        bus.subscribe(LafManagerListener.TOPIC, (LafManagerListener) source -> applyTheme());
        bus.subscribe(EditorColorsManager.TOPIC,
                (EditorColorsListener) (EditorColorsScheme scheme) -> {
                    applyTheme();
                    sendCodeOptions();
                });

        root.add(b.getComponent(), BorderLayout.CENTER);
        b.loadURL(server.indexUrl());
    }

    public @NotNull JComponent getComponent() {
        return root;
    }

    public void setIdeUndo(@Nullable java.util.function.Consumer<Boolean> handler) {
        this.ideUndo = handler;
    }

    /**
     * 이 탭이 보이는지 알려 줍니다.
     *
     * Script·Source·연결 탭에서 코드를 고치는 동안에도 같은 문서라서 캔버스를
     * 다시 그리게 됩니다. 보이지 않을 때는 미루고, 다시 보일 때 한 번만 보냅니다.
     */
    public void setActive(boolean active) {
        boolean was = this.active;
        this.active = active;
        if (active && !was) {
            alarm.cancelAllRequests();
            sendDocument(false);
        }
    }

    /**
     * Ctrl+Z / Ctrl+Y 를 웹뷰에 넘깁니다.
     *
     * 웹뷰 안 코드 편집기에 포커스가 있으면 그 편집기가 되돌리고,
     * 아니면 ideUndo 로 되돌아와 IDE 되돌리기를 합니다.
     */
    public void requestUndo(boolean redo) {
        if (!bridgeReady) {
            if (ideUndo != null) ideUndo.accept(redo);
            return;
        }
        exec("if (window.__wsUndo) { window.__wsUndo(" + redo + "); }");
    }

    /** 고른 컴포넌트의 부모를 고릅니다(Ctrl+P). */
    public void selectParent() {
        if (bridgeReady) exec("if (window.__wsSelectParent) { window.__wsSelectParent(); }");
    }

    public @Nullable JComponent getPreferredFocusedComponent() {
        JBCefBrowser b = browser;
        return b == null ? root : b.getComponent();
    }

    /** 웹뷰가 읽어도 되는 폴더. 화면 XML 주변과 WebSquare 설치본입니다. */
    private void allowRoots(WsWebServer server) {
        VirtualFile wsRoot = WsCssResolver.findWebSquareRoot(file);
        if (wsRoot != null && wsRoot.getParent() != null) {
            server.allowRoot(Path.of(wsRoot.getParent().getPath()));
        }
        Path webRoot = WsProject.webRoot(file);
        if (webRoot != null) server.allowRoot(webRoot);
        if (file.getParent() != null) server.allowRoot(Path.of(file.getParent().getPath()));
        Path fonts = ideFontDir();
        if (fonts != null) server.allowRoot(fonts);
        server.allowRoot(WsProject.installRoot());
        server.allowRoot(WsProject.cssRoot());
        Path defs = WsProject.definitionFile();
        if (defs != null && defs.getParent() != null) server.allowRoot(defs.getParent());
    }

    private static JComponent message(String text) {
        JBLabel l = new JBLabel("<html><div style='text-align:center'>" + text + "</div></html>");
        l.setHorizontalAlignment(SwingConstants.CENTER);
        return l;
    }

    // ---------- 페이지 준비 ----------

    /**
     * 페이지가 올라온 뒤의 준비.
     *
     * <b>순서와 가둠이 중요합니다.</b> 화면을 그리는 데 꼭 필요한 것(다리 걸기,
     * 호스트 설정, 문서 보내기)을 먼저 하고, 곁다리(테마·글꼴·옵션)는 뒤에
     * 각각 따로 가둡니다. 전에는 글꼴 CSS 를 만드는 단계가 맨 앞에 있어서 거기서
     * 한 번 터지면 다리도 안 걸리고 문서도 안 가서 탭이 통째로 죽었습니다.
     */
    private void onLoaded() {
        safely("다리 걸기", this::installBridge);
        safely("호스트 설정", this::sendHostConfig);
        safely("문서 보내기", () -> sendDocument(true));
        safely("테마", this::applyTheme);
        safely("글꼴 확대/축소", this::installCodeZoom);
        safely("코드 편집기 테마", this::sendCodeTheme);
        safely("코드 편집기 옵션", this::sendCodeOptions);
    }

    /** 한 단계가 터져도 나머지는 계속합니다. 알림은 띄우지 않고 로그에 남깁니다. */
    private void safely(@NotNull String what, @NotNull Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            LOG.warn("WebSquare 디자이너 준비 중 '" + what + "' 단계에서 실패했습니다", t);
        }
    }

    /** IDE 가 들고 있는 글꼴 폴더. 설치본 안에 있습니다. */
    private static @Nullable Path ideFontDir() {
        try {
            Path dir = Path.of(PathManager.getHomePath(), "lib", "fonts");
            return Files.isDirectory(dir) ? dir : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 에디터 글꼴을 웹뷰가 실제로 쓸 수 있게 먹입니다.
     *
     * Chromium 은 <b>시스템에 깔린</b> 글꼴만 압니다. JetBrains Mono 처럼 IDE
     * 안에만 있는 글꼴은 이름만 줘도 못 찾고 monospace 로 떨어집니다. 그래서
     * 글꼴 파일을 로컬 서버로 내주고 {@code @font-face} 로 묶어 줍니다.
     */
    private static @NotNull String fontFaceCss() {
        EditorColorsScheme scheme = EditorColorsManager.getInstance().getGlobalScheme();
        String family = scheme == null ? null : scheme.getEditorFontName();
        Path dir = ideFontDir();
        if (family == null || family.isBlank() || dir == null) return "";

        String stem = family.replace(" ", "");
        StringBuilder sb = new StringBuilder();
        for (String[] face : new String[][]{
                {"-Regular", "normal", "normal"},
                {"-Bold", "bold", "normal"},
                {"-Italic", "normal", "italic"},
                {"-BoldItalic", "bold", "italic"}}) {
            Path found = null;
            for (String ext : new String[]{".ttf", ".otf"}) {
                Path p = dir.resolve(stem + face[0] + ext);
                if (Files.isRegularFile(p)) {
                    found = p;
                    break;
                }
            }
            if (found == null && "-Regular".equals(face[0])) {
                for (String ext : new String[]{".ttf", ".otf"}) {
                    Path p = dir.resolve(stem + ext);
                    if (Files.isRegularFile(p)) {
                        found = p;
                        break;
                    }
                }
            }
            if (found == null) continue;
            String url = WsWebServer.getInstance().fileUrl(found);
            if (url == null) continue;
            sb.append("@font-face{font-family:\"").append(family).append("\";")
                    .append("src:url(\"").append(url).append("\");")
                    .append("font-weight:").append(face[1]).append(';')
                    .append("font-style:").append(face[2]).append(';')
                    .append("font-display:block}");
        }
        return sb.toString();
    }

    /** IntelliJ 테마를 VS Code CSS 변수로 심습니다. 없으면 전부 검정으로 떨어집니다. */
    private void applyTheme() {
        exec(themeJs());
        for (WsPopupWindow p : livePopups()) p.applyTheme(themeJs());
    }

    private static String themeJs() {
        return ("(function(){var s=document.getElementById('ws-theme');"
                + "if(!s){s=document.createElement('style');s.id='ws-theme';"
                + "document.head.appendChild(s);}"
                + "s.textContent=" + WsJson.str(WsTheme.cssVariables()) + ";"
                + "document.body.classList.remove('vscode-light','vscode-dark');"
                + "document.body.classList.add(" + WsJson.str(WsTheme.bodyClass()) + ");})();");
    }

    /** 코드 에디터 글꼴 크기를 기억하는 자리. 화면마다 다르게 둘 이유가 없습니다. */
    private static final String CODE_FONT_KEY = "designerCodeFontSize";
    /** 코드 편집기 색 덮어쓰기 — 모든 언어 공통 층과 이 언어만의 층. */
    private static final String THEME_COMMON_KEY = "codeThemeCommon";
    private static final String THEME_OWN_KEY = "codeThemeOwn";
    /** 고른 코드 편집기 테마. 빈 값이면 덧칠 없이 IntelliJ 밝음·어두움만 따라갑니다. */
    private static final String THEME_PICK_KEY = "codeThemePick";

    /** 함께 넣어 둔 테마들. 파일 이름 → 보여 줄 이름. */
    private static final Map<String, String> BUILT_IN_THEMES = new LinkedHashMap<>();

    static {
        BUILT_IN_THEMES.put("intellij-dark", "IntelliJ Dark");
        BUILT_IN_THEMES.put("intellij-light", "IntelliJ Light");
        BUILT_IN_THEMES.put("github-dark", "GitHub Dark");
        BUILT_IN_THEMES.put("github-light", "GitHub Light");
        BUILT_IN_THEMES.put("one-dark", "One Dark");
        BUILT_IN_THEMES.put("one-light", "One Light");
    }

    private static final String FOLLOW_IDE = "IntelliJ 테마 따라가기 (기본)";

    /** 덧칠 층 하나를 글로 적습니다. 빈 것은 저장하지 않습니다. */
    private static @Nullable String overlayOf(@Nullable Object value) {
        if (!(value instanceof Map<?, ?> map) || map.isEmpty()) return null;
        return WsJson.write(value);
    }

    /**
     * 저장해 둔 코드 편집기 색을 웹뷰로 보냅니다.
     *
     * {@code theme:"vscode"} 는 밝음·어두움을 본문 클래스(인텔리제이 테마에서
     * 정합니다)에 맡기는 쪽입니다. 그 위에 사용자가 고른 색을 덧칠합니다.
     */
    private void sendCodeTheme() {
        WsViewStore store = WsViewStore.getInstance();
        String pick = store.get(THEME_PICK_KEY);
        String json = themeJson(pick);
        String common = store.get(THEME_COMMON_KEY);
        String own = store.get(THEME_OWN_KEY);

        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        if (json != null) {
            sb.append("\"json\":").append(WsJson.str(json));
            sb.append(",\"id\":").append(WsJson.str(pick));
            sb.append(",\"label\":").append(WsJson.str(themeLabel(pick)));
            first = false;
        }
        if (common != null && !common.isBlank()) {
            if (!first) sb.append(',');
            sb.append("\"common\":").append(common);
            first = false;
        }
        if (own != null && !own.isBlank()) {
            if (!first) sb.append(',');
            sb.append("\"own\":").append(own);
        }
        sb.append('}');
        // 테마 .json 을 층으로 바꾸는 코드는 core 에 있습니다. host.js 가 그것을
        // 씁니다 — 같은 로직을 Java 로 옮겨 적지 않으려는 것입니다.
        exec("if(window.__wsCodeTheme)window.__wsCodeTheme(" + WsJson.str(sb.toString()) + ");");
    }

    /** 고른 테마의 .json 글자. 빈 값이면 null(덧칠 없음). */
    private static @Nullable String themeJson(@Nullable String pick) {
        if (pick == null || pick.isBlank()) return null;
        try {
            if (BUILT_IN_THEMES.containsKey(pick)) {
                try (InputStream in = WsDesignerPanel.class.getResourceAsStream("/themes/" + pick + ".json")) {
                    if (in == null) return null;
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            Path file = Path.of(pick);
            return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        } catch (Exception e) {
            LOG.warn("코드 편집기 테마를 읽지 못했습니다: " + pick, e);
            return null;
        }
    }

    private static @NotNull String themeLabel(@Nullable String pick) {
        if (pick == null || pick.isBlank()) return FOLLOW_IDE;
        String built = BUILT_IN_THEMES.get(pick);
        if (built != null) return built;
        Path file = Path.of(pick);
        Path name = file.getFileName();
        return name == null ? pick : name.toString().replaceFirst("\\.json$", "");
    }

    /**
     * 웹뷰 코드 에디터에서 Ctrl(맥은 Cmd) + 휠로 글자 크기를 바꿉니다.
     *
     * JCEF 는 Ctrl+휠을 브라우저 확대로 받습니다. 그러면 패널까지 전부 커지므로
     * 코드 에디터 안에서는 가로채 글꼴 크기만 바꿉니다. 바꾼 값은 플러그인이
     * 기억합니다.
     */
    private void installCodeZoom() {
        int saved = savedCodeFont();
        exec("(function(){"
                + "var d=document.documentElement;"
                + (saved > 0 ? "d.style.setProperty('--ws-code-size'," + saved + "+'px');" : "")
                + "if(window.__wsCodeZoom)return;window.__wsCodeZoom=true;"
                + "function cur(){var v=getComputedStyle(d).getPropertyValue('--ws-code-size');"
                + "var n=parseFloat(v);return isFinite(n)&&n>0?n:13;}"
                + "document.addEventListener('wheel',function(e){"
                + "if(!e.ctrlKey&&!e.metaKey)return;"
                + "var t=e.target;if(!t||!t.closest||!t.closest('.cm-editor'))return;"
                + "e.preventDefault();e.stopPropagation();"
                + "var n=Math.max(6,Math.min(48,cur()+(e.deltaY<0?1:-1)));"
                + "d.style.setProperty('--ws-code-size',n+'px');"
                + "if(window.__wsToHost)window.__wsToHost(JSON.stringify("
                + "{type:'codeFontSize',size:n}));"
                + "},{capture:true,passive:false});})();");
    }

    private static int savedCodeFont() {
        String raw = WsViewStore.getInstance().get(CODE_FONT_KEY);
        if (raw == null || raw.isBlank()) return 0;
        try {
            int n = Integer.parseInt(raw.trim());
            return n >= 6 && n <= 48 ? n : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void installBridge() {
        JBCefJSQuery q = query;
        if (q == null) return;
        exec("window.__wsToHost = function(payload) { " + q.inject("payload") + " };"
                + "if (window.__wsFlush) window.__wsFlush();");
        bridgeReady = true;
    }

    /** 호스트 번들이 파일을 읽을 수 있게 주소와 프로젝트 경로를 알려 줍니다. */
    private void sendHostConfig() {
        WsWebServer server = WsWebServer.getInstance();
        Path webRoot = WsProject.webRoot(file);
        Path defs = WsProject.definitionFile();
        Path install = WsProject.installRoot();

        WsJson cfg = WsJson.obj()
                .put("fsUrl", server.fsUrl())
                .put("stateUrl", server.stateUrl())
                .put("resBase", server.resBase())
                .put("sep", WsProject.sep())
                .put("cwd", file.getParent() == null ? "" : file.getParent().getPath());
        if (webRoot != null) cfg.put("webRoot", webRoot.toString());
        if (install != null) cfg.put("installRoot", install.toString());
        if (defs != null) cfg.put("definitionFile", defs.toString());
        cfg.put("screenFile", file.getPath().replace('/', java.io.File.separatorChar));
        String skin = WsProject.skinPath(webRoot);
        if (skin != null) cfg.put("skinPath", skin);

        exec("window.__wsHost = " + cfg.done() + ";"
                + "if (window.__wsHostReady) window.__wsHostReady();");
    }

    // ---------- 자바 -> 웹뷰 ----------

    private void exec(String js) {
        JBCefBrowser b = browser;
        if (b == null) return;
        b.getCefBrowser().executeJavaScript(js, b.getCefBrowser().getURL(), 0);
    }

    /** 웹뷰로 바로 보냅니다(호스트 번들을 거치지 않는 메시지). */
    private void post(String json) {
        if (!bridgeReady) return;
        exec("window.__wsFromHost(" + WsJson.str(json) + ");");
    }

    /**
     * 화면 원문을 호스트 번들에 넘깁니다.
     * 하위 화면·이미지 주소를 붙여 웹뷰로 보내는 일은 번들이 합니다.
     */
    private void sendDocument(boolean force) {
        if (document == null) return;
        long version = ReadAction.compute(document::getModificationStamp);
        if (!force && version == sentVersion) return;
        sentVersion = version;

        // Script 본문은 호스트 번들이 직접 뽑습니다. 저장 범위를 잡는 함수와
        // 같은 출처라야 편집한 줄이 어긋나지 않습니다.
        String json = WsJson.obj()
                .put("version", version)
                .put("text", ReadAction.compute(document::getText))
                .done();
        exec("if (window.__wsHostDoc) window.__wsHostDoc(" + WsJson.str(json) + ");");
    }

    // ---------- 웹뷰 -> 자바 ----------

    private void onMessage(@Nullable String payload) {
        if (payload == null || payload.isBlank()) return;
        Map<String, Object> m;
        try {
            m = Json.asMap(Json.parse(payload));
        } catch (Exception e) {
            LOG.warn("웹뷰 메시지 파싱 실패: " + abbreviate(payload), e);
            return;
        }
        if (m == null) return;
        String type = Json.asString(m.get("type"));
        if (type == null) return;

        switch (type) {
            case "ready" -> {
                // 문서가 먼저입니다. 테마·옵션은 곁다리이고 host.js 가 올라온
                // 뒤라야 훅이 있으므로 여기서 한 번 더 보냅니다.
                safely("문서 보내기", () -> sendDocument(true));
                safely("코드 편집기 테마", this::sendCodeTheme);
                safely("코드 편집기 옵션", this::sendCodeOptions);
            }
            case "applyEdits" -> applyEdits(m);
            case "ideUndo" -> {
                if (ideUndo != null) ideUndo.accept(Boolean.TRUE.equals(m.get("redo")));
            }
            case "settingsMenu" -> openSettings(Json.asString(m.get("item")));
            case "saveThemeCustomizations" -> {
                // 웹뷰의 '테마 색 덮어쓰기…' 가 보냅니다. 여태 버리고 있어서
                // 색을 골라도 사라졌습니다.
                WsViewStore store = WsViewStore.getInstance();
                store.put(THEME_COMMON_KEY, overlayOf(m.get("common")));
                store.put(THEME_OWN_KEY, overlayOf(m.get("own")));
                sendCodeTheme();
            }
            case "codeFontSize" -> {
                int n = Json.asInt(m.get("size"), 0);
                if (n >= 6 && n <= 48) {
                    WsViewStore.getInstance().put(CODE_FONT_KEY, String.valueOf(n));
                }
            }
            case "openFile" -> {
                String path = Json.asString(m.get("path"));
                if (!WsOpen.open(project, path,
                        Json.asInt(m.get("line"), -1), Json.asInt(m.get("ch"), 0),
                        Json.asInt(m.get("endLine"), -1), Json.asInt(m.get("endCh"), 0))) {
                    post(WsJson.obj().put("type", "toast")
                            .put("message", "파일을 열지 못했습니다: " + path).done());
                }
            }
            case "openAction" -> {
                String action = Json.asString(m.get("action"));
                if (!WsOpen.openAction(project, action)) {
                    // 무엇으로 찾았는지 함께 알려 줍니다. 규칙을 맞추는 단서가 됩니다.
                    String tried = action == null ? "" : String.join(", ", WsAutoLink.needlesOf(action));
                    post(WsJson.obj().put("type", "toast")
                            .put("message", "이 요청 URL 을 처리하는 Controller 를 찾지 못했습니다: "
                                    + action + (tried.isBlank() ? "" : " (찾아본 글자: " + tried + ")"))
                            .done());
                }
            }
            case "preview" -> openPreview(m);
            case "navigate" -> {
                JBCefBrowser b = browser;
                if (b != null) {
                    WsOpen.navigate(project, Boolean.TRUE.equals(m.get("back")),
                            DataManager.getInstance().getDataContext(b.getComponent()));
                }
            }
            case "nativeMenu" -> showNativeMenu(m);
            case "popOut" -> openPopupWindow(m);
            case "popupRelay" -> {
                String msg = WsJson.write(m.get("msg"));
                for (WsPopupWindow p : livePopups()) p.deliver(msg);
            }
            // 디자이너 저장소가 바뀌었습니다(문서 등). 떠 있는 팝업 창들도 같은 값으로.
            case "popupSync" -> {
                for (WsPopupWindow p : livePopups()) p.deliver(payload);
            }
            case "warn" -> LOG.warn("웹뷰: " + Json.asString(m.get("message")));
            case "toast" -> LOG.info("웹뷰: " + Json.asString(m.get("message")));
            default ->
                // 편집 메시지는 다음 단계입니다. 무엇이 오는지 로그로 남깁니다.
                    LOG.info("[WebSquare] 아직 처리하지 않는 메시지: " + type
                            + "  " + abbreviate(payload));
        }
    }

    // ---------- 웹뷰 메뉴를 Swing 으로 ----------

    /**
     * 웹뷰의 우클릭·설정 메뉴를 Swing 팝업으로 띄웁니다. 웹뷰 DOM 은 브라우저 영역
     * 밖에 그릴 수 없어서, 디자인 탭이 작으면 메뉴가 잘렸습니다. Swing 팝업은 창
     * 밖으로도 나갑니다. 항목 모양은 웹뷰가 숨긴 DOM 에서 읽어 보내고, 고른 항목은
     * 번호로 돌려주면 웹뷰가 그 버튼을 누릅니다. 닫기만 하면 id 없이 돌려줍니다.
     */
    private void showNativeMenu(Map<String, Object> m) {
        JBCefBrowser b = browser;
        int token = Json.asInt(m.get("token"), 0);
        if (b == null) return;
        JComponent comp = b.getComponent();
        boolean[] done = {false};
        java.util.function.IntConsumer reply = id -> {
            if (done[0]) return;
            done[0] = true;
            WsJson r = WsJson.obj().put("type", "nativeMenuResult").put("token", token);
            if (id >= 0) r.put("id", id);
            post(r.done());
        };
        JPopupMenu popup = new com.intellij.openapi.ui.JBPopupMenu();
        fillNativeMenu(popup, Json.asList(m.get("items")), reply);
        if (popup.getComponentCount() == 0 || !comp.isShowing()) {
            reply.accept(-1);
            return;
        }
        popup.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) { }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
                // 항목을 누른 경우 actionPerformed 가 뒤에 오므로 한 박자 늦춰 확인합니다.
                SwingUtilities.invokeLater(() -> reply.accept(-1));
            }
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });

        // CSS 픽셀 → 컴포넌트 픽셀. 확대·HiDPI 를 따로 계산하지 않고 실제 폭의 비로 맞춥니다.
        double css = Json.asDouble(m.get("viewWidth"), 0);
        double k = css > 0 && comp.getWidth() > 0 ? comp.getWidth() / css : 1;
        double x = Json.asDouble(m.get("x"), 0) * k, y = Json.asDouble(m.get("y"), 0) * k;
        double w = Json.asDouble(m.get("w"), 0) * k, h = Json.asDouble(m.get("h"), 0) * k;
        String placement = String.valueOf(Json.asString(m.get("placement")));
        Dimension size = popup.getPreferredSize();
        int px = (int) Math.round(x), py = (int) Math.round(y);
        if (w > 0 || h > 0) {
            if (placement.startsWith("right")) {
                px = (int) Math.round(x + w);
            } else {
                py = (int) Math.round(y + h + 2);
                if (placement.endsWith("end")) px = (int) Math.round(x + w) - size.width;
            }
        }
        popup.show(comp, px, py);
    }

    // ---------- 팝업을 따로 된 창으로 ----------

    /** 떠 있는 팝업 창. 팝업마다 열쇠(key)가 있어 같은 팝업은 창 하나만. */
    private final Map<String, WsPopupWindow> popupWindows = new LinkedHashMap<>();

    private List<WsPopupWindow> livePopups() {
        popupWindows.values().removeIf(WsPopupWindow::isDisposed);
        return new ArrayList<>(popupWindows.values());
    }

    /** 팝업 창 수를 웹뷰에 알립니다. 없으면 웹뷰는 저장소가 바뀌어도 보내지 않습니다. */
    private void sendPopupCount() {
        post("{\"type\":\"popupWindows\",\"count\":" + livePopups().size() + "}");
    }

    /**
     * 디자인 탭의 팝업을 따로 된 창(모달)으로 띄웁니다. 창은 하나만: 떠 있으면 그 창을 앞으로.
     * 창이 닫힐 때까지 돌아오지 않습니다. 웹뷰는 답(popupWindows)을 받을 때까지 새 창을 청하지 않습니다.
     */
    private void openPopupWindow(Map<String, Object> m) {
        JBCefBrowser b = browser;
        String popup = Json.asString(m.get("popup"));
        List<WsPopupWindow> live = livePopups();
        if (!live.isEmpty()) {
            live.get(0).toFront();
            sendPopupCount();
            return;
        }
        if (b == null || popup == null || !b.getComponent().isShowing()) {
            sendPopupCount();
            return;
        }
        String key = String.valueOf(Json.asString(m.get("key")));
        JComponent comp = b.getComponent();
        double css = Json.asDouble(m.get("viewWidth"), 0);
        double k = css > 0 && comp.getWidth() > 0 ? comp.getWidth() / css : 1;
        WsPopupWindow w = new WsPopupWindow(comp, popup, m.get("props"), m.get("state"), k,
                raw -> exec("if (window.__wsRelay) window.__wsRelay(" + WsJson.str(raw) + ");"),
                this::post,
                themeJs());
        popupWindows.put(key, w);
        activePopup = w;
        Disposer.register(this, w);
        Disposer.register(w, () -> {
            if (activePopup == w) activePopup = null;
            ApplicationManager.getApplication().invokeLater(this::sendPopupCount, ModalityState.any());
        });
        sendPopupCount();
        w.show();
    }

    private static void fillNativeMenu(JComponent menu, @Nullable List<Object> items,
                                       java.util.function.IntConsumer reply) {
        if (items == null) return;
        for (Object o : items) {
            Map<String, Object> it = Json.asMap(o);
            if (it == null) continue;
            String kind = String.valueOf(Json.asString(it.get("kind")));
            String label = Json.asString(it.get("label"));
            switch (kind) {
                case "sep" -> {
                    if (menu instanceof JPopupMenu p) p.addSeparator();
                    else if (menu instanceof JMenu j) j.addSeparator();
                }
                case "hint" -> {
                    JMenuItem hint = new com.intellij.openapi.ui.JBMenuItem(label == null ? "" : label);
                    hint.setEnabled(false);
                    menu.add(hint);
                }
                case "sub" -> {
                    JMenu sub = new JMenu();
                    sub.setText(label == null ? "" : label);
                    fillNativeMenu(sub, Json.asList(it.get("items")), reply);
                    menu.add(sub);
                }
                case "item" -> {
                    int id = Json.asInt(it.get("id"), -1);
                    String hint = Json.asString(it.get("hint"));
                    String text = hint == null || hint.isBlank() ? (label == null ? "" : label)
                            : "<html>" + escapeHtml(label == null ? "" : label)
                            + "&nbsp;&nbsp;&nbsp;<font color='gray'>" + escapeHtml(hint) + "</font></html>";
                    Object checked = it.get("checked");
                    JMenuItem item = checked instanceof Boolean c
                            ? new JCheckBoxMenuItem(text, c)
                            : new com.intellij.openapi.ui.JBMenuItem(text);
                    item.setEnabled(!Boolean.TRUE.equals(it.get("disabled")));
                    String tip = Json.asString(it.get("tooltip"));
                    if (tip != null && !tip.isBlank()) item.setToolTipText(tip);
                    item.addActionListener(e -> reply.accept(id));
                    menu.add(item);
                }
                default -> { }
            }
        }
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * 웹뷰가 계산한 편집을 문서에 적용합니다.
     *
     * 무엇을 어떻게 바꿀지는 호스트 번들이 원본 로직으로 계산하고,
     * 자바는 적용만 합니다. 되돌리기·저장이 IDE 와 맞물리도록
     * 하나의 WriteCommandAction 으로 묶습니다.
     */
    private void applyEdits(Map<String, Object> m) {
        if (document == null) return;
        List<Object> raw = Json.asList(m.get("changes"));
        if (raw == null || raw.isEmpty()) return;
        int base = Json.asInt(m.get("base"), 0);
        int length = document.getTextLength();

        List<Edit> edits = new ArrayList<>(raw.size());
        for (Object o : raw) {
            Map<String, Object> c = Json.asMap(o);
            if (c == null) continue;
            int start = base + Json.asInt(c.get("start"), -1);
            int end = base + Json.asInt(c.get("end"), -1);
            String text = Json.asString(c.get("replacement"));
            if (start < 0 || end < start || end > length) {
                LOG.warn("편집 범위가 문서를 벗어났습니다: " + start + ".." + end + " / " + length);
                return;
            }
            String replacement = text == null ? "" : text;
            // 내용이 같은 편집은 적용하지 않습니다. 쓸데없이 문서를 건드리면
            // 되돌리기 기록과 git diff 가 더러워집니다.
            if (document.getText(new TextRange(start, end)).equals(replacement)) continue;
            edits.add(new Edit(start, end, replacement));
        }
        if (edits.isEmpty()) return;

        // 뒤에서부터 적용해야 앞쪽 위치가 밀리지 않습니다.
        edits.sort(Comparator.comparingInt((Edit e) -> e.start).reversed());
        for (int i = 1; i < edits.size(); i++) {
            if (edits.get(i).end > edits.get(i - 1).start) {
                LOG.warn("겹치는 편집이 와서 적용하지 않았습니다.");
                return;
            }
        }

        if (!FileDocumentManager.getInstance().requestWriting(document, project)) return;
        WriteCommandAction.runWriteCommandAction(project, "WebSquare 화면 편집", null, () -> {
            for (Edit e : edits) {
                document.replaceString(e.start, e.end, e.text);
            }
        });

        // 우리가 낸 편집은 기다리지 않고 바로 알려 줍니다. 웹뷰는 바뀐 문서가
        // 돌아와야 다음 입력을 보내므로, 여기서 늦추면 입력이 밀립니다.
        alarm.cancelAllRequests();
        sendDocument(true);
    }

    private record Edit(int start, int end, String text) {
    }

    /**
     * ▶ 현재 화면 브라우저로 보기.
     *
     * 웹뷰가 만든 스냅샷(캔버스와 같은 Shadow DOM 마크업 + 스타일)을 플러그인이
     * 띄운 로컬 서버에 올리고 기본 브라우저로 엽니다. 화면을 더 고치면 번호가
     * 올라가 열려 있는 탭이 알아서 다시 읽습니다.
     */
    private void openPreview(Map<String, Object> m) {
        WsWebServer server = WsWebServer.getInstance();
        if (!server.isRunning()) return;
        List<String> imports = new ArrayList<>();
        List<Object> raw = Json.asList(m.get("imports"));
        if (raw != null) {
            for (Object o : raw) {
                String href = Json.asString(o);
                if (href != null && !href.isBlank()) imports.add(href);
            }
        }
        server.setPreview(Json.asString(m.get("title")), Json.asString(m.get("markup")), imports);
        if (Boolean.TRUE.equals(m.get("open"))) {
            BrowserUtil.browse(server.previewUrl());
        }
    }

    /** 톱니바퀴 메뉴. VS Code 명령 대신 플러그인 설정 화면을 엽니다. */
    private void openSettings(@Nullable String item) {
        if ("setup".equals(item) || "settings".equals(item)) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, WsConfigurable.class);
            return;
        }
        if ("codeTheme".equals(item)) {
            chooseCodeTheme();
            return;
        }
        if ("importCodeTheme".equals(item)) {
            importCodeTheme();
            return;
        }
        // 코드 테마·SQL 방언은 아직 IntelliJ 쪽에 붙이지 않았습니다.
        post(WsJson.obj()
                .put("type", "toast")
                .put("message", "이 설정은 아직 IntelliJ 판에 없습니다: " + item)
                .done());
    }

    /** 함께 넣어 둔 테마와 가져온 테마 중에서 고릅니다. */
    private void chooseCodeTheme() {
        WsViewStore store = WsViewStore.getInstance();
        String current = store.get(THEME_PICK_KEY);

        List<String> picks = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        picks.add("");
        labels.add(FOLLOW_IDE);
        BUILT_IN_THEMES.forEach((id, label) -> {
            picks.add(id);
            labels.add(label);
        });
        // 바깥에서 가져온 것을 쓰고 있으면 목록에 남겨 둡니다
        if (current != null && !current.isBlank() && !BUILT_IN_THEMES.containsKey(current)) {
            picks.add(current);
            labels.add(themeLabel(current) + "  (가져온 파일)");
        }

        JBPopupFactory.getInstance()
                .createPopupChooserBuilder(labels)
                .setTitle("코드 편집기 테마")
                .setSelectedValue(themeLabel(current), true)
                .setItemChosenCallback(label -> {
                    int at = labels.indexOf(label);
                    if (at < 0) return;
                    store.put(THEME_PICK_KEY, picks.get(at).isBlank() ? null : picks.get(at));
                    sendCodeTheme();
                })
                .createPopup()
                .showCenteredInCurrentWindow(project);
    }

    /** VS Code 테마 .json 을 골라 씁니다. 파일은 그대로 두고 경로만 기억합니다. */
    private void importCodeTheme() {
        // 파일 고르기 창구는 오래 안 바뀐 쪽으로만 씁니다. 팩토리 메서드는
        // 버전마다 바뀌어 폐쇄망에서 빌드가 깨지면 되돌리기가 번거롭습니다.
        FileChooserDescriptor descriptor =
                new FileChooserDescriptor(true, false, false, false, false, false)
                        .withFileFilter(f -> "json".equalsIgnoreCase(f.getExtension()));
        VirtualFile picked = FileChooser.chooseFile(descriptor, project, null);
        if (picked == null) return;
        WsViewStore.getInstance().put(THEME_PICK_KEY, picked.getPath());
        sendCodeTheme();
    }

    /**
     * 코드 편집기 공통 옵션을 IntelliJ 설정에서 읽어 보냅니다.
     *
     * SQL 방언은 요청에 따라 손대지 않고 기본값으로 둡니다.
     */
    private void sendCodeOptions() {
        EditorSettingsExternalizable editor = EditorSettingsExternalizable.getInstance();
        boolean wrap = editor != null && editor.isUseSoftWraps();
        EditorColorsScheme scheme = EditorColorsManager.getInstance().getGlobalScheme();
        boolean ligatures = scheme != null && scheme.getFontPreferences().useLigatures();
        post(WsJson.obj()
                .put("type", "codeOptions")
                .put("wordWrap", wrap)
                .put("sqlDialect", "standard")
                .put("fontFeatures", ligatures ? "\"liga\" on, \"calt\" on" : "\"liga\" off, \"calt\" off")
                .done());
    }

    /** 웹뷰 콘솔·요소를 직접 봅니다. 폐쇄망에서 원인을 찾을 유일한 창구입니다. */
    public void openDevtools() {
        JBCefBrowser b = browser;
        if (b == null) return;
        b.openDevtools();
    }

    private static String abbreviate(String s) {
        return s.length() <= 300 ? s : s.substring(0, 300) + "…";
    }

    @Override
    public void dispose() {
        browser = null;
        query = null;
    }
}
