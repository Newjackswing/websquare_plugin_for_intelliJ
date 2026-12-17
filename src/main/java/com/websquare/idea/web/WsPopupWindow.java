package com.websquare.idea.web;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.jcef.JBCefBrowser;
import com.intellij.ui.jcef.JBCefBrowserBase;
import com.intellij.ui.jcef.JBCefJSQuery;
import com.intellij.util.ui.JBUI;
import com.websquare.idea.js.Json;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefLoadHandlerAdapter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 디자인 탭의 팝업(그리드 만들기 등)을 띄우는 따로 된 창.
 *
 * 웹뷰 DOM 은 브라우저 영역 밖에 그릴 수 없어서 디자인 탭이 작으면 팝업이 잘렸습니다.
 * 그래서 창(JDialog) 안에 웹뷰를 하나 더 두고 같은 번들을 "팝업 하나만 그리는" 모드로
 * 띄웁니다. 팝업 화면과 동작은 웹뷰 것을 그대로 씁니다.
 *
 * <ul>
 *   <li>열 때 필요한 값(props)은 디자이너 웹뷰가 보낸 것을 그대로 넘깁니다.</li>
 *   <li>팝업 창이 보내는 메시지는 디자이너 웹뷰의 호스트(host.js)로 넘겨,
 *       디자이너가 보낸 것처럼 처리합니다(편집은 늘 한 곳 {@code applyEdits} 로).</li>
 *   <li>호스트의 답 중 팝업이 기다리는 것({@code popupAck})은 이 창으로 돌려줍니다.</li>
 *   <li>모달입니다: 떠 있는 동안 뒤 편집기는 쓸 수 없습니다. IDE 의 모달 대화상자
 *       ({@link DialogWrapper})라서 그 동안 IDE 의 {@code invokeLater} 는 이 창의 모달 상태를
 *       넘는 것만 돕니다. 그래서 이 창의 메시지는 {@link ModalityState#any()} 로 받고(쓰기 없음),
 *       디자이너는 {@link #modality()} 로 받아 편집(쓰기)이 이 창 아래에서 돌게 합니다.</li>
 * </ul>
 */
final class WsPopupWindow implements Disposable {

    private static final Logger LOG = Logger.getInstance(WsPopupWindow.class);

    private final String popup;
    private final String propsJson;
    private final String stateJson;
    private final Consumer<String> toDesigner;
    private final double scale;
    private final JComponent owner;
    private final Consumer<String> relay;
    private final String themeJs;

    private final Dialog dialog;
    /** 창이 뜬 뒤의 모달 상태. 디자이너 메시지를 이 상태로 돌려야 창이 떠 있는 동안에도 편집이 됩니다. */
    private volatile @Nullable ModalityState modality;
    private @Nullable JBCefBrowser browser;
    private boolean bridgeReady;
    private boolean sized;
    private boolean disposed;

    /**
     * @param scale   CSS 픽셀 → 화면 픽셀(디자이너 웹뷰에서 잰 비)
     * @param state      팝업이 읽는 디자이너 저장소 값(문서·정의·이미지·테마)
     * @param relay      팝업이 보낸 메시지(JSON 글자)를 디자이너 호스트로 넘기는 곳
     * @param toDesigner 팝업이 디자이너 웹뷰의 함수를 부르는 메시지(popupCall)를 넘기는 곳
     * @param themeJs    테마 변수를 심는 스크립트(디자이너와 같은 것)
     */
    WsPopupWindow(@NotNull JComponent owner, @NotNull String popup,
                  @Nullable Object props, @Nullable Object state, double scale,
                  @NotNull Consumer<String> relay, @NotNull Consumer<String> toDesigner,
                  @NotNull String themeJs) {
        this.owner = owner;
        this.popup = popup;
        this.propsJson = WsJson.write(props);
        this.stateJson = WsJson.write(state);
        this.toDesigner = toDesigner;
        this.scale = scale > 0 ? scale : 1;
        this.relay = relay;
        this.themeJs = themeJs;

        JBCefBrowser b = new JBCefBrowser();
        browser = b;
        Disposer.register(this, b);
        JBCefJSQuery q = JBCefJSQuery.create((JBCefBrowserBase) b);
        Disposer.register(this, q);
        // 모달 창이 떠 있는 동안에도 돌아야 합니다(창을 그리고 디자이너로 넘기기만, 쓰기 없음).
        q.addHandler(payload -> {
            ApplicationManager.getApplication().invokeLater(() -> onMessage(payload), ModalityState.any());
            return null;
        });
        b.getJBCefClient().addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadEnd(CefBrowser cb, CefFrame frame, int httpStatusCode) {
                if (!frame.isMain()) return;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (disposed) return;
                    exec("window.__wsToHost = function(payload) { " + q.inject("payload") + " };"
                            + "if (window.__wsFlush) window.__wsFlush();");
                    bridgeReady = true;
                    exec(WsPopupWindow.this.themeJs);
                }, ModalityState.any());
            }
        }, b.getCefBrowser());

        dialog = new Dialog(owner, b.getComponent());
        // 크기는 팝업이 처음 그려진 뒤 알려 줍니다. 그 전엔 적당한 크기로 둡니다.
        dialog.setSize(px(MIN_WIDTH), px(360));
        dialog.getWindow().addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                // 모달 창 안이므로 지금 상태가 이 창의 모달 상태입니다.
                modality = ModalityState.current();
            }
        });
        b.loadURL(WsWebServer.getInstance().popupUrl());
    }

    /** 창을 띄웁니다. 모달이라 창이 닫힐 때까지 돌아오지 않습니다(그 동안 이벤트는 돕니다). */
    void show() {
        if (!disposed) dialog.show();
    }

    /** 디자이너 메시지를 돌릴 모달 상태(창이 뜨기 전이면 null). */
    @Nullable ModalityState modality() {
        return disposed ? null : modality;
    }

    /** 팝업 창의 가장 작은 폭(CSS 픽셀). 표가 있는 팝업이 좌우로 밀리지 않게 넉넉히. */
    private static final int MIN_WIDTH = 760;

    /** 버튼 줄 없이 웹뷰만 담는 IDE 모달 대화상자. ESC 는 웹뷰(팝업)가 처리합니다. */
    private final class Dialog extends DialogWrapper {
        private final JComponent content;

        Dialog(JComponent owner, JComponent content) {
            super(owner, true);
            this.content = content;
            setTitle("WebSquare");
            setModal(true);
            init();
        }

        @Override
        protected JComponent createCenterPanel() {
            return content;
        }

        @Override
        protected JComponent createSouthPanel() {
            return null;
        }

        @Override
        protected Action @NotNull [] createActions() {
            return new Action[0];
        }

        @Override
        protected Border createContentPaneBorder() {
            return JBUI.Borders.empty();
        }

        @Override
        public void doCancelAction(AWTEvent source) {
            // ESC: 팝업 안의 목록·입력이 먼저 받습니다. 팝업 자신도 ESC 로 닫힙니다(closePopup).
            if (source instanceof ActionEvent) return;
            super.doCancelAction(source);
        }

        @Override
        protected void dispose() {
            super.dispose();
            Disposer.dispose(WsPopupWindow.this);
        }
    }

    private int px(double css) {
        return (int) Math.round(css * scale);
    }

    /** 디자이너 웹뷰 위 가운데에, 화면을 벗어나지 않게 둡니다. */
    private void place(Dimension content) {
        Window win = dialog.getWindow();
        Insets in = win.getInsets();
        int w = content.width + in.left + in.right;
        int h = content.height + in.top + in.bottom;
        GraphicsConfiguration gc = owner.getGraphicsConfiguration();
        Rectangle screen = gc != null ? gc.getBounds() : new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        if (gc != null) {
            Insets si = Toolkit.getDefaultToolkit().getScreenInsets(gc);
            screen = new Rectangle(screen.x + si.left, screen.y + si.top,
                    screen.width - si.left - si.right, screen.height - si.top - si.bottom);
        }
        // 넉넉하게(좌우 스크롤이 생기지 않게), 그러나 화면을 다 가리지는 않게
        w = Math.min(Math.max(w, px(MIN_WIDTH)), screen.width * 4 / 5);
        h = Math.min(h, screen.height * 17 / 20);
        int x, y;
        if (owner.isShowing()) {
            Point o = owner.getLocationOnScreen();
            x = o.x + (owner.getWidth() - w) / 2;
            y = o.y + (owner.getHeight() - h) / 2;
        } else {
            x = screen.x + (screen.width - w) / 2;
            y = screen.y + (screen.height - h) / 2;
        }
        x = Math.max(screen.x, Math.min(x, screen.x + screen.width - w));
        y = Math.max(screen.y, Math.min(y, screen.y + screen.height - h));
        win.setBounds(x, y, w, h);
    }

    private void onMessage(@Nullable String payload) {
        if (disposed || payload == null || payload.isBlank()) return;
        Map<String, Object> m;
        try {
            m = Json.asMap(Json.parse(payload));
        } catch (Exception e) {
            LOG.warn("팝업 창 메시지 파싱 실패", e);
            return;
        }
        if (m == null) return;
        String type = String.valueOf(Json.asString(m.get("type")));
        switch (type) {
            // 디자이너 호스트로 넘기면 안 됩니다: 'ready' 는 호스트가 처음부터 다시 준비합니다.
            case "ready" -> deliver("{\"type\":\"openPopup\",\"popup\":" + WsJson.str(popup)
                    + ",\"props\":" + propsJson + ",\"state\":" + stateJson + "}");
            case "popupCall" -> toDesigner.accept(payload);
            case "popupSize" -> {
                if (sized) return;
                sized = true;
                String title = Json.asString(m.get("title"));
                if (title != null && !title.isBlank()) dialog.setTitle(title);
                place(new Dimension(px(Json.asDouble(m.get("width"), MIN_WIDTH)),
                        px(Json.asDouble(m.get("height"), 360))));
            }
            case "closePopup" -> Disposer.dispose(this);
            default -> relay.accept(payload);
        }
    }

    /** 디자이너 호스트의 답을 팝업 창으로 넘깁니다. */
    void deliver(@NotNull String json) {
        if (!bridgeReady) return;
        exec("window.__wsFromHost(" + WsJson.str(json) + ");");
    }

    private void exec(String js) {
        JBCefBrowser b = browser;
        if (b == null || disposed) return;
        b.getCefBrowser().executeJavaScript(js, b.getCefBrowser().getURL(), 0);
    }

    /** IDE 테마가 바뀌면 디자이너와 함께 바꿉니다. */
    void applyTheme(@NotNull String js) {
        if (bridgeReady) exec(js);
    }

    /** 이미 떠 있는 창을 다시 열려고 하면 앞으로 가져옵니다. */
    void toFront() {
        if (disposed) return;
        dialog.toFront();
    }

    boolean isDisposed() {
        return disposed;
    }

    @Override
    public void dispose() {
        if (disposed) return;
        disposed = true;
        browser = null;
        if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
    }
}
