package com.websquare.idea.js;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.websquare.idea.WsResource;
import com.websquare.idea.WsSettings;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/** tern 형식 WebSquare.json 을 읽어 보관합니다. */
public final class WsJsApiService {

    private static final Logger LOG = Logger.getInstance(WsJsApiService.class);

    private volatile Map<String, Object> root = Collections.emptyMap();
    private volatile boolean loaded = false;
    private volatile String lastError = null;
    private volatile String loadedFrom = null;

    public static WsJsApiService getInstance() {
        return ApplicationManager.getApplication().getService(WsJsApiService.class);
    }

    public synchronized void invalidate() {
        loaded = false;
        root = Collections.emptyMap();
        lastError = null;
        loadedFrom = null;
    }

    public Map<String, Object> root() {
        ensureLoaded();
        return root;
    }

    public @Nullable String getLastError() {
        ensureLoaded();
        return lastError;
    }

    public @Nullable String getLoadedFrom() {
        ensureLoaded();
        return loadedFrom;
    }

    private void ensureLoaded() {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            loaded = true;
            WsResource p = WsSettings.getInstance().findTernJson();
            if (p == null) {
                lastError = "WebSquare.json 을 찾지 못했습니다."
                        + " 설정에서 WebSquare Studio 폴더를 지정하십시오.";
                return;
            }
            try {
                String text;
                try (var in = p.open()) {
                    text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                Map<String, Object> m = Json.asMap(Json.parse(text));
                root = m == null ? Collections.emptyMap() : m;
                loadedFrom = p.label();
                LOG.info("WebSquare JS API 로드: " + p);
            } catch (Exception e) {
                lastError = "WebSquare.json 파싱 실패: " + e.getMessage();
                LOG.warn("WebSquare.json 파싱 실패: " + p, e);
            }
        }
    }

    /** 점으로 구분된 경로를 따라 내려갑니다. 예: "WebSquare.uiplugin.grid" */
    public @Nullable Map<String, Object> resolve(String dottedPath) {
        Map<String, Object> cur = root();
        if (dottedPath.isBlank()) return cur;
        for (String seg : dottedPath.split("\\.")) {
            if (seg.isBlank()) continue;
            Object next = cur.get(seg);
            if (next instanceof String) return Collections.emptyMap();
            Map<String, Object> m = Json.asMap(next);
            if (m == null) return null;
            cur = m;
        }
        return cur;
    }
}
