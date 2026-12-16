package com.websquare.idea.web;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/** 디자이너 페이지와 따로 된 팝업 창 페이지의 차이. 팝업 창에 host.js 가 붙으면 호스트가 둘이 됩니다. */
public class WsWebServerPageTest extends BasePlatformTestCase {

    private static String get(String url) throws Exception {
        HttpClient c = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
        return c.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    public void testPages() throws Exception {
        WsWebServer server = WsWebServer.getInstance();
        assertTrue(server.isRunning());
        String index = get(server.indexUrl());
        String popup = get(server.popupUrl());
        assertTrue(index.contains("<script src=\"host.js\"></script>"));
        assertTrue(index.contains("window.__wsNativeMenu = true;"));
        assertTrue(index.contains("window.__wsNativePopup = true;"));
        assertTrue(index.contains("window.__wsSyntheticDrag = true;"));
        assertFalse(index.contains("__wsPopupWindow"));
        assertFalse(popup.contains("host.js"));
        assertTrue(popup.contains("window.__wsPopupWindow = true;"));
        assertTrue(popup.contains("webview.js"));
        assertTrue(popup.contains("window.__wsFromHost"));
    }
}
