package com.websquare.idea.web;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Base64;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 웹뷰를 띄우기 위한 로컬 HTTP 서버.
 *
 * JCEF 의 loadHTML 로는 ES 모듈(import)을 쓸 수 없어서, 번들을 실제 origin 에서
 * 내려줘야 합니다. VS Code 도 같은 이유로 전용 스킴으로 웹뷰 자원을 서빙합니다.
 * 이 서버는 화면 CSS·이미지 주소를 푸는 역할(asWebviewUri 대체)도 함께 합니다.
 *
 * 127.0.0.1 에만 바인딩하고, 경로 앞에 난수 토큰을 두며, 허용 폴더 밖의 파일은
 * 내려주지 않습니다.
 */
public final class WsWebServer implements Disposable {

    private static final Logger LOG = Logger.getInstance(WsWebServer.class);

    /** 번들이 들어 있는 클래스패스 경로. */
    private static final String RES = "/webview/";

    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("mjs", "text/javascript; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("map", "application/json; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("ttf", "font/ttf"),
            Map.entry("woff", "font/woff"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("txt", "text/plain; charset=utf-8"));

    private final String token;

    private String previewTitle = "WebSquare";
    private String previewMarkup = "";
    private List<String> previewImports = List.of();
    private volatile long previewVersion = 0;
    private final HttpServer server;
    private final int port;
    /** 파일을 내려줄 수 있는 폴더. 프로젝트 웹 루트와 엔진 루트를 등록합니다. */
    private final List<Path> roots = new CopyOnWriteArrayList<>();

    public static WsWebServer getInstance() {
        return ApplicationManager.getApplication().getService(WsWebServer.class);
    }

    public WsWebServer() {
        byte[] rnd = new byte[16];
        new SecureRandom().nextBytes(rnd);
        token = HexFormat.of().formatHex(rnd);
        HttpServer s = null;
        int p = -1;
        try {
            s = HttpServer.create(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            s.createContext("/", this::handle);
            s.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "WebSquare-webview-http");
                t.setDaemon(true);
                return t;
            }));
            s.start();
            p = s.getAddress().getPort();
            LOG.info("WebSquare 웹뷰 서버 시작: 127.0.0.1:" + p);
        } catch (IOException e) {
            LOG.error("웹뷰 서버를 띄우지 못했습니다", e);
        }
        server = s;
        port = p;
    }

    public boolean isRunning() {
        return server != null && port > 0;
    }

    /** 웹뷰를 열 주소. */
    public String indexUrl() {
        return base() + "/index.html";
    }

    /** 따로 된 팝업 창의 페이지. 호스트 번들(host.js) 없이 웹뷰만 띄웁니다. */
    public String popupUrl() {
        return base() + "/popup.html";
    }

    public String base() {
        return "http://127.0.0.1:" + port + "/" + token;
    }

    /** 이 폴더 아래 파일을 웹뷰에 내려줄 수 있게 허용합니다. */
    public void allowRoot(@Nullable Path dir) {
        if (dir == null) return;
        Path abs = dir.toAbsolutePath().normalize();
        if (!Files.isDirectory(abs)) return;
        for (Path r : roots) {
            if (abs.startsWith(r)) return;
        }
        roots.add(abs);
    }

    /** 허용 폴더 안의 파일을 웹뷰가 읽을 수 있는 주소로 바꿉니다(asWebviewUri 대체). */
    /** 호스트 JS 가 파일 경로를 주소로 바꿀 때 쓰는 앞부분. */
    public String resBase() {
        return base() + "/res/";
    }

    /** 호스트 JS 의 파일 읽기 창구. */
    public String fsUrl() {
        return base() + "/fs";
    }

    /** 보기 설정 창구. */
    public String stateUrl() {
        return base() + "/state";
    }

    public @Nullable String fileUrl(@Nullable Path file) {
        if (file == null) return null;
        Path abs = file.toAbsolutePath().normalize();
        if (!allowed(abs)) return null;
        return base() + "/res/" + URLEncoder.encode(abs.toString(), StandardCharsets.UTF_8);
    }

    private boolean allowed(Path abs) {
        for (Path r : roots) {
            if (abs.startsWith(r)) return true;
        }
        return false;
    }

    // ---------- 요청 처리 ----------

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String prefix = "/" + token;
            if (!path.startsWith(prefix)) {
                send(ex, 403, "text/plain; charset=utf-8", "forbidden".getBytes(StandardCharsets.UTF_8));
                return;
            }
            String rest = path.substring(prefix.length());
            if (rest.isEmpty() || rest.equals("/")) rest = "/index.html";

            if (rest.equals("/index.html")) {
                send(ex, 200, TYPES.get("html"), indexHtml().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (rest.equals("/popup.html")) {
                send(ex, 200, TYPES.get("html"), popupHtml().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (rest.equals("/fs")) {
                serveFs(ex);
                return;
            }
            if (rest.equals("/state")) {
                serveState(ex);
                return;
            }
            if (rest.equals("/preview")) {
                servePreview(ex);
                return;
            }
            if (rest.equals("/preview/v")) {
                sendJson(ex, 200, "{\"v\":" + previewVersion + "}");
                return;
            }
            if (rest.startsWith("/res/")) {
                serveFile(ex, rest.substring(5));
                return;
            }
            serveBundle(ex, rest);
        } catch (Exception e) {
            LOG.warn("웹뷰 요청 처리 실패: " + ex.getRequestURI(), e);
            try {
                send(ex, 500, "text/plain; charset=utf-8",
                        "error".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // 이미 닫힌 연결
            }
        } finally {
            ex.close();
        }
    }

    /** 브라우저 미리보기 주소. */
    public String previewUrl() {
        return base() + "/preview";
    }

    /**
     * 디자인 캔버스 스냅샷을 담아 둡니다.
     *
     * 마크업과 스타일은 웹뷰가 원본 로직으로 만들어 보냅니다. 여기서는 그것을
     * 감싸는 껍데기만 만들고, 화면이 바뀌면 열려 있는 탭이 알아서 다시 읽게
     * 번호를 올립니다.
     */
    public synchronized void setPreview(@Nullable String title, @Nullable String markup,
                                        @NotNull List<String> imports) {
        this.previewTitle = title == null ? "WebSquare" : title;
        this.previewMarkup = markup == null ? "" : markup;
        this.previewImports = List.copyOf(imports);
        this.previewVersion++;
    }

    private void servePreview(HttpExchange ex) throws IOException {
        String title;
        String markup;
        List<String> imports;
        long version;
        synchronized (this) {
            title = previewTitle;
            markup = previewMarkup;
            imports = previewImports;
            version = previewVersion;
        }
        if (markup.isEmpty()) {
            send(ex, 404, "text/plain; charset=utf-8",
                    "미리보기할 화면이 없습니다.".getBytes(StandardCharsets.UTF_8));
            return;
        }
        StringBuilder sb = new StringBuilder(markup.length() + 2048);
        sb.append("<!doctype html>\n<html lang=\"ko\">\n<head>\n<meta charset=\"utf-8\">\n");
        sb.append("<title>").append(escapeHtml(title)).append("</title>\n");
        sb.append("<style>html,body{margin:0;height:100%}#host{height:100%}</style>\n");
        for (String href : imports) {
            // https 주소만 받습니다(웹뷰에서 이미 걸렀지만 한 번 더).
            if (!href.regionMatches(true, 0, "https://", 0, 8)) continue;
            sb.append("<link rel=\"stylesheet\" href=\"").append(escapeHtml(href)).append("\">\n");
        }
        sb.append("</head>\n<body>\n<div id=\"host\"><template shadowrootmode=\"open\">\n");
        sb.append(markup);
        sb.append("\n</template></div>\n<script>\n");
        // 화면이 바뀌면 다시 읽습니다. 플러그인이 올린 번호만 봅니다.
        sb.append("(function(){var v=").append(version).append(";")
                .append("setInterval(function(){fetch('preview/v',{cache:'no-store'})")
                .append(".then(function(r){return r.json();})")
                .append(".then(function(j){if(j.v!==v){location.reload();}})")
                .append(".catch(function(){});},1000);})();");
        sb.append("\n</script>\n</body>\n</html>\n");
        send(ex, 200, "text/html; charset=utf-8", sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /**
     * 보기 설정 읽기·쓰기. GET 이면 전부, POST 면 한 항목을 저장합니다.
     * 값의 뜻은 해석하지 않고 웹뷰가 쓰는 JSON 그대로 담아 둡니다.
     */
    private void serveState(HttpExchange ex) throws IOException {
        WsViewStore store = WsViewStore.getInstance();
        if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
            StringBuilder sb = new StringBuilder("{\"ok\":true,\"result\":{");
            boolean first = true;
            for (Map.Entry<String, String> e : store.all().entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(WsJson.str(e.getKey())).append(':').append(e.getValue());
            }
            sendJson(ex, 200, sb.append("}}").toString());
            return;
        }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false,\"error\":\"method\"}");
            return;
        }
        String body;
        try (InputStream in = ex.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String key = jsonField(body, "key");
        if (key == null || key.isBlank()) {
            sendJson(ex, 200, "{\"ok\":false,\"error\":\"key 없음\"}");
            return;
        }
        // value 는 모양이 제각각이라 글자로 꺼내지 않고 JSON 조각을 그대로 떼어 둡니다.
        String value = jsonValueSlice(body, "value");
        store.put(key, value);
        sendJson(ex, 200, "{\"ok\":true,\"result\":{}}");
    }

    /**
     * 평평한 JSON 에서 한 키의 값을 글자 그대로(JSON 조각으로) 떼어 냅니다.
     * 객체·배열·숫자·참거짓을 모두 그대로 보존해야 하므로 파싱하지 않습니다.
     */
    private static @Nullable String jsonValueSlice(String json, String name) {
        String key = "\"" + name + "\"";
        int i = json.indexOf(key);
        if (i < 0) return null;
        i = json.indexOf(':', i + key.length());
        if (i < 0) return null;
        i++;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length()) return null;
        int start = i;
        char c = json.charAt(i);
        if (c == '"') {
            for (i++; i < json.length(); i++) {
                char d = json.charAt(i);
                if (d == '\\') {
                    i++;
                } else if (d == '"') {
                    return json.substring(start, i + 1);
                }
            }
            return null;
        }
        if (c == '{' || c == '[') {
            int depth = 0;
            boolean inStr = false;
            for (; i < json.length(); i++) {
                char d = json.charAt(i);
                if (inStr) {
                    if (d == '\\') {
                        i++;
                    } else if (d == '"') {
                        inStr = false;
                    }
                    continue;
                }
                if (d == '"') {
                    inStr = true;
                } else if (d == '{' || d == '[') {
                    depth++;
                } else if (d == '}' || d == ']') {
                    if (--depth == 0) return json.substring(start, i + 1);
                }
            }
            return null;
        }
        while (i < json.length() && ",}] \t\r\n".indexOf(json.charAt(i)) < 0) i++;
        String raw = json.substring(start, i);
        return raw.equals("null") ? null : raw.isEmpty() ? null : raw;
    }

    /**
     * 호스트 JS 의 파일 읽기. JCEF 안에서는 디스크를 못 읽어 여기로 물어봅니다.
     * 허용한 폴더 밖은 거부합니다.
     */
    private void serveFs(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false,\"error\":\"method\"}");
            return;
        }
        String body;
        try (InputStream in = ex.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String op = jsonField(body, "op");
        String target = jsonField(body, "path");
        if (op == null || target == null) {
            sendJson(ex, 200, "{\"ok\":false,\"error\":\"bad request\"}");
            return;
        }
        Path abs;
        try {
            abs = Path.of(target).toAbsolutePath().normalize();
        } catch (Exception e) {
            sendJson(ex, 200, "{\"ok\":false,\"error\":\"bad path\"}");
            return;
        }
        if (!allowed(abs)) {
            sendJson(ex, 200, "{\"ok\":false,\"error\":\"허용되지 않은 경로\"}");
            return;
        }
        try {
            sendJson(ex, 200, switch (op) {
                case "stat" -> statJson(abs);
                case "access" -> Files.exists(abs)
                        ? "{\"ok\":true,\"result\":{}}"
                        : "{\"ok\":false,\"error\":\"없음\"}";
                case "readText" -> "{\"ok\":true,\"result\":{\"text\":"
                        + WsJson.str(WsFiles.readText(abs)) + "}}";
                case "readBytes" -> "{\"ok\":true,\"result\":{\"base64\":"
                        + WsJson.str(Base64.getEncoder().encodeToString(Files.readAllBytes(abs))) + "}}";
                case "readdir" -> readdirJson(abs);
                default -> "{\"ok\":false,\"error\":\"unknown op\"}";
            });
        } catch (NoSuchFileException e) {
            sendJson(ex, 200, "{\"ok\":false,\"error\":\"없음\"}");
        } catch (Exception e) {
            sendJson(ex, 200, "{\"ok\":false,\"error\":" + WsJson.str(String.valueOf(e.getMessage())) + "}");
        }
    }

    private static String statJson(Path abs) throws IOException {
        BasicFileAttributes a = Files.readAttributes(abs, BasicFileAttributes.class);
        return "{\"ok\":true,\"result\":{\"file\":" + a.isRegularFile()
                + ",\"dir\":" + a.isDirectory()
                + ",\"mtimeMs\":" + a.lastModifiedTime().toMillis()
                + ",\"size\":" + a.size() + "}}";
    }

    private static String readdirJson(Path dir) throws IOException {
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"result\":{\"entries\":[");
        try (var stream = Files.list(dir)) {
            boolean first = true;
            for (Path p : (Iterable<Path>) stream::iterator) {
                if (!first) sb.append(',');
                first = false;
                boolean dirFlag = Files.isDirectory(p);
                sb.append("{\"name\":").append(WsJson.str(String.valueOf(p.getFileName())))
                        .append(",\"dir\":").append(dirFlag)
                        .append(",\"file\":").append(!dirFlag && Files.isRegularFile(p))
                        .append('}');
            }
        }
        return sb.append("]}}").toString();
    }

    /** 평평한 JSON 에서 문자열 값 하나만 꺼냅니다. 요청 본문이 단순해 파서를 쓰지 않습니다. */
    private static @Nullable String jsonField(String json, String name) {
        String key = "\"" + name + "\"";
        int i = json.indexOf(key);
        if (i < 0) return null;
        i = json.indexOf(':', i + key.length());
        if (i < 0) return null;
        i++;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        StringBuilder sb = new StringBuilder();
        for (i++; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\') {
                if (++i >= json.length()) break;
                char e = json.charAt(i);
                switch (e) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (i + 4 < json.length()) {
                            sb.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> sb.append(e);
                }
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return null;
    }

    private static void sendJson(HttpExchange ex, int code, String json) throws IOException {
        send(ex, code, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    /** 플러그인에 넣어 둔 번들 파일. */
    private void serveBundle(HttpExchange ex, String rest) throws IOException {
        // 경로 조작 차단
        if (rest.contains("..") || rest.contains("\\")) {
            send(ex, 403, "text/plain", "forbidden".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String resource = RES + rest.substring(1);
        try (InputStream in = WsWebServer.class.getResourceAsStream(resource)) {
            if (in == null) {
                send(ex, 404, "text/plain; charset=utf-8",
                        ("not found: " + rest).getBytes(StandardCharsets.UTF_8));
                return;
            }
            byte[] body = in.readAllBytes();
            ex.getResponseHeaders().add("Cache-Control", "no-cache");
            send(ex, 200, type(rest), body);
        }
    }

    /** 허용 폴더 안의 실제 파일(화면 CSS·이미지 등). */
    private void serveFile(HttpExchange ex, String encoded) throws IOException {
        String decoded = URLDecoder.decode(encoded, StandardCharsets.UTF_8);
        Path file;
        try {
            file = Path.of(decoded).toAbsolutePath().normalize();
        } catch (Exception e) {
            send(ex, 400, "text/plain", "bad path".getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (!allowed(file) || !Files.isRegularFile(file)) {
            send(ex, 404, "text/plain; charset=utf-8",
                    "not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] body = Files.readAllBytes(file);
        ex.getResponseHeaders().add("Cache-Control", "no-cache");
        send(ex, 200, type(file.getFileName().toString()), body);
    }

    private static String type(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return TYPES.getOrDefault(ext, "application/octet-stream");
    }

    private static void send(HttpExchange ex, int code, String contentType, byte[] body)
            throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    /**
     * 호스트 페이지. 원본 확장의 HTML 과 같은 구조이고,
     * acquireVsCodeApi 를 자바 브리지로 바꿔 끼우는 조각만 앞에 붙입니다.
     *
     * 브리지 함수(__wsToHost)는 페이지가 뜬 뒤 자바가 주입하므로,
     * 그 전에 보낸 메시지는 큐에 모아 두고 주입된 뒤 흘려보냅니다.
     */
    private String indexHtml() {
        return """
                <!DOCTYPE html>
                <html lang="ko">
                <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <link rel="stylesheet" href="webview.css">
                <style id="ws-theme"></style>
                <script>
                (function () {
                  window.__wsQueue = [];
                  // 메뉴는 Swing 팝업으로(웹뷰 영역 밖으로 나가게). menu.tsx 가 봅니다.
                  window.__wsNativeMenu = true;
                  // 팝업은 따로 된 창으로(WsPopupWindow). main.tsx 가 봅니다.
                  window.__wsNativePopup = true;
                  // 내장 브라우저(JCEF OSR)는 HTML 끌기를 시작하지 못합니다 → 포인터로 흉내(dragPolyfill.ts)
                  window.__wsSyntheticDrag = true;
                  window.acquireVsCodeApi = function () {
                    return {
                      postMessage: function (msg) {
                        var s = JSON.stringify(msg);
                        if (window.__wsToHost) { window.__wsToHost(s); }
                        else { window.__wsQueue.push(s); }
                      },
                      getState: function () { return window.__wsState; },
                      setState: function (s) { window.__wsState = s; return s; }
                    };
                  };
                  // 자바 -> 웹뷰
                  window.__wsFromHost = function (json) {
                    try {
                      window.postMessage(JSON.parse(json), '*');
                    } catch (e) {
                      console.error('wsFromHost parse error', e, json);
                    }
                  };
                  window.__wsFlush = function () {
                    var q = window.__wsQueue || [];
                    window.__wsQueue = [];
                    for (var i = 0; i < q.length; i++) { window.__wsToHost(q[i]); }
                  };
                  window.addEventListener('error', function (e) {
                    if (window.__wsToHost) {
                      window.__wsToHost(JSON.stringify({ type: 'warn',
                        message: 'webview error: ' + (e && e.message) }));
                    }
                  });
                })();
                </script>
                </head>
                <body>
                <div id="root"></div>
                <script src="host.js"></script>
                <script type="module" src="webview.js"></script>
                </body>
                </html>
                """;
    }

    /**
     * 따로 된 팝업 창(WsPopupWindow)의 페이지. index.html 과 같되 호스트 번들이 없고,
     * 웹뷰는 팝업 하나만 그리는 모드(__wsPopupWindow)로 뜹니다. 메시지는 자바가
     * 디자이너의 호스트로 넘깁니다.
     */
    private String popupHtml() {
        return indexHtml()
                .replace("<script src=\"host.js\"></script>\n", "")
                .replace("window.__wsQueue = [];", "window.__wsQueue = []; window.__wsPopupWindow = true;");
    }

    @Override
    public void dispose() {
        if (server != null) server.stop(0);
    }
}
