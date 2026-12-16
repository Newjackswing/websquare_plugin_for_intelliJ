package com.websquare.idea.web;

import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * IntelliJ 테마를 VS Code 의 CSS 변수로 바꿔 줍니다.
 *
 * ForWebsquare5 웹뷰의 CSS 는 --vscode-* 변수 133개를 씁니다.
 * VS Code 는 이 변수를 웹뷰에 심어 주지만 JCEF 에는 없어서, 정의하지 않으면
 * 전부 기본값(대개 검정·투명)으로 떨어져 화면이 어둡고 글자가 안 보입니다.
 *
 * 그래서 IDE 의 실제 색에서 기본 몇 가지를 읽고, 나머지는 거기서 파생시킵니다.
 */
public final class WsTheme {

    private WsTheme() {
    }

    /** 지금 테마가 어두운지. 패널 배경 밝기로 판단해 API 의존을 줄입니다. */
    public static boolean isDark() {
        return luminance(panelBg()) < 0.5;
    }

    /** 웹뷰에 넣을 &lt;style&gt; 내용. */
    public static String cssVariables() {
        Map<String, String> v = variables();
        StringBuilder sb = new StringBuilder(4096);
        sb.append(":root{");
        for (Map.Entry<String, String> e : v.entrySet()) {
            sb.append("--vscode-").append(e.getKey()).append(':').append(e.getValue()).append(';');
        }
        sb.append('}');
        // 웹뷰가 배경을 깔지 않는 영역이 있어 본문 기본값도 맞춥니다.
        sb.append("html,body{background:").append(hex(panelBg()))
                .append(";color:").append(hex(fg())).append(";}");
        sb.append(splitterCss());
        sb.append(completionCss());
        sb.append(tooltipCss());
        sb.append(codeFontCss());
        return sb.toString();
    }

    /**
     * 웹뷰 코드 에디터(CodeMirror)가 인텔리제이 에디터 글꼴을 쓰게 합니다.
     *
     * 크기는 {@code --ws-code-size} 로 따로 둡니다. Ctrl+휠로 바꿀 때는
     * {@code documentElement} 의 인라인 스타일에 올리므로, 테마를 다시 심어도
     * (여기 적는 기본값보다 인라인이 우선이라) 사용자가 고른 크기가 남습니다.
     */
    private static String codeFontCss() {
        EditorColorsScheme scheme = EditorColorsManager.getInstance().getGlobalScheme();
        int size = scheme != null ? scheme.getEditorFontSize() : 13;
        return ":root{--ws-code-size:" + size + "px;}"
                + ".cm-editor,.cm-editor .cm-content,.cm-editor .cm-gutters,"
                + ".cm-editor .cm-lineNumbers{"
                + "font-family:var(--vscode-editor-font-family,monospace)!important;"
                + "font-size:var(--ws-code-size)!important;}";
    }

    /**
     * 영역 사이 스플리터를 눈에 띄게 합니다.
     *
     * 원본은 1px 선에 손잡이 투명도 0.5 라서 어느 테마에서나 잘 안 보입니다.
     * 선을 굵히고 색을 올리고, 끌 수 있는 범위도 넓힙니다.
     * webview.css 뒤에 들어가므로 같은 선택자로 덮어씁니다.
     */
    private static String splitterCss() {
        Color fg = fg();
        Color bg = panelBg();
        String line = hex(mix(fg, bg, 0.3f));
        String grip = hex(mix(fg, bg, 0.1f));
        String active = hex(focusColor());
        return ".resizer{background:" + line + ";}"
                + ".resizer[aria-orientation=\"vertical\"]{width:4px;}"
                + ".resizer[aria-orientation=\"horizontal\"]{height:4px;}"
                + ".resizer::before{inset:0 -4px;}"
                + ".resizer[aria-orientation=\"horizontal\"]::before{inset:-4px 0;}"
                // 손잡이 방향은 orientation 으로만 정합니다. 가로 구분선에 세로
                // 손잡이가 겹치면 십자 모양이 됩니다.
                + ".resizer::after{background:" + grip + ";opacity:1;border-radius:2px;}"
                + ".resizer[aria-orientation=\"vertical\"]::after{width:4px;height:40px;}"
                + ".resizer[aria-orientation=\"horizontal\"]::after{width:40px;height:4px;}"
                + ".resizer.right-panel-split{background:" + line + ";}"
                + ".resizer:hover,.resizer[data-separator=\"hover\"],"
                + ".resizer[data-separator=\"active\"]{background:" + active + ";}"
                + ".resizer:hover::after,.resizer[data-separator=\"hover\"]::after,"
                + ".resizer[data-separator=\"active\"]::after{background:" + active + ";opacity:1;}"
                + ".resizer.collapsed{width:0;visibility:hidden;}";
    }

    /**
     * 자동완성 목록에서 이름이 잘리는 문제를 고칩니다.
     *
     * 원본은 이름 칸을 {@code flex: 0 1 auto} 로 둬서 줄어들 수 있습니다.
     * 글꼴 폭이 조금만 달라져도 {@code scwin} 이 {@code scwi} 로 잘립니다.
     * 이름은 줄어들지 않게 하고, 오른쪽 설명 칸이 대신 줄어들게 합니다.
     */
    private static String completionCss() {
        return ".code-editor .cm-editor .cm-tooltip-autocomplete .cm-completionLabel"
                + "{flex:0 0 auto;overflow:visible;text-overflow:clip;padding-right:2px;}"
                + ".code-editor .cm-editor .cm-tooltip-autocomplete .cm-completionDetail"
                + "{flex:0 1 auto;min-width:0;}"
                + ".code-editor .cm-editor .cm-tooltip.cm-tooltip-autocomplete > ul"
                + "{min-width:320px;}"
                + ".code-editor .cm-editor .cm-tooltip-autocomplete > ul > li{padding-right:12px;}";
    }

    /** 플러그인이 직접 그리는 버튼 설명 상자. JCEF 는 브라우저 기본 툴팁을 안 띄웁니다. */
    private static String tooltipCss() {
        Color bg = isDark() ? lighten(panelBg(), 0.1f) : Color.WHITE;
        return "#ws-tip{position:fixed;z-index:2147483647;max-width:360px;"
                + "padding:4px 8px;border-radius:4px;pointer-events:none;"
                + "font-family:" + quoteFamily(UIUtil.getLabelFont().getFamily()) + ";"
                + "font-size:" + UIUtil.getLabelFont().getSize() + "px;line-height:1.45;"
                + "white-space:pre-line;opacity:0;visibility:hidden;"
                + "background:" + hex(bg) + ";color:" + hex(fg()) + ";"
                + "border:1px solid " + hex(border()) + ";"
                + "box-shadow:0 2px 10px " + (isDark() ? "rgba(0,0,0,.5)" : "rgba(0,0,0,.2)") + ";}"
                + "#ws-tip.on{opacity:1;visibility:visible;}";
    }

    public static String bodyClass() {
        return isDark() ? "vscode-dark" : "vscode-light";
    }

    private static Map<String, String> variables() {
        Color fg = fg();
        Color bg = panelBg();
        Color border = border();
        Color editorBg = editorBg();
        Color editorFg = editorFg();
        Color listSelBg = listSelectionBg();
        Color listSelFg = listSelectionFg();
        Color inputBg = inputBg();
        Color buttonBg = buttonBg();
        Color buttonFg = buttonFg();
        Color link = linkFg();
        boolean dark = isDark();

        Color desc = mix(fg, bg, 0.45f);
        Color disabled = mix(fg, bg, 0.6f);
        Color hover = dark ? lighten(bg, 0.07f) : darken(bg, 0.05f);
        Color widgetBg = dark ? lighten(bg, 0.05f) : bg;
        Color sideBar = dark ? darken(bg, 0.03f) : darken(bg, 0.02f);
        Color focus = focusColor();
        Color scrollbar = alpha(fg, dark ? 0.22f : 0.26f);

        Map<String, String> m = new LinkedHashMap<>();

        // 기본
        m.put("foreground", hex(fg));
        m.put("descriptionForeground", hex(desc));
        m.put("disabledForeground", hex(disabled));
        m.put("errorForeground", hex(error()));
        m.put("focusBorder", hex(focus));
        m.put("icon-foreground", hex(fg));
        m.put("widget-border", hex(border));
        m.put("widget-shadow", dark ? "rgba(0,0,0,.45)" : "rgba(0,0,0,.18)");
        m.put("panel-border", hex(border));
        m.put("sash-hoverBorder", hex(focus));
        m.put("titleBar-activeBackground", hex(bg));
        m.put("sideBar-background", hex(sideBar));
        m.put("sideBarSectionHeader-background", hex(dark ? lighten(sideBar, 0.04f) : darken(sideBar, 0.03f)));
        m.put("toolbar-hoverBackground", hex(hover));
        m.put("badge-background", hex(focus));
        m.put("badge-foreground", hex(contrastOn(focus)));

        // 글꼴
        Font uiFont = UIUtil.getLabelFont();
        m.put("font-family", quoteFamily(uiFont.getFamily()));
        m.put("font-size", uiFont.getSize() + "px");
        EditorColorsScheme scheme = scheme();
        String editorFamily = scheme != null ? scheme.getEditorFontName() : Font.MONOSPACED;
        int editorSize = scheme != null ? scheme.getEditorFontSize() : 13;
        m.put("editor-font-family", quoteFamily(editorFamily) + ",monospace");
        m.put("editor-font-size", editorSize + "px");
        m.put("editor-font-weight", "normal");

        // 에디터
        m.put("editor-background", hex(editorBg));
        m.put("editor-foreground", hex(editorFg));
        m.put("editor-lineHighlightBackground", hex(dark ? lighten(editorBg, 0.05f) : darken(editorBg, 0.03f)));
        m.put("editor-selectionBackground", hex(selectionBg()));
        m.put("editor-findMatchBackground", hex(alpha(new Color(0xFFC400), 0.45f)));
        m.put("editor-findMatchHighlightBackground", hex(alpha(new Color(0xFFC400), 0.25f)));
        m.put("editorLineNumber-foreground", hex(mix(editorFg, editorBg, 0.55f)));
        Color guide = mix(editorFg, editorBg, 0.78f);
        Color guideOn = mix(editorFg, editorBg, 0.5f);
        m.put("editorIndentGuide-background", hex(guide));
        m.put("editorIndentGuide-background1", hex(guide));
        m.put("editorIndentGuide-activeBackground", hex(guideOn));
        m.put("editorIndentGuide-activeBackground1", hex(guideOn));
        m.put("editorCodeLens-foreground", hex(desc));
        m.put("editorLink-activeForeground", hex(link));
        m.put("editorInfo-foreground", hex(info()));
        m.put("editorWarning-foreground", hex(warning()));
        m.put("problemsWarningIcon-foreground", hex(warning()));
        m.put("minimap-background", hex(editorBg));

        // 위젯 / 팝업
        m.put("editorWidget-background", hex(widgetBg));
        m.put("editorWidget-foreground", hex(fg));
        m.put("editorWidget-border", hex(border));
        m.put("editorHoverWidget-background", hex(widgetBg));
        m.put("editorHoverWidget-foreground", hex(fg));
        m.put("editorHoverWidget-border", hex(border));
        m.put("editorSuggestWidget-background", hex(widgetBg));
        m.put("editorSuggestWidget-foreground", hex(fg));
        m.put("editorSuggestWidget-border", hex(border));
        m.put("editorSuggestWidget-selectedBackground", hex(listSelBg));
        m.put("editorSuggestWidget-selectedForeground", hex(listSelFg));
        m.put("editorSuggestWidget-highlightForeground", hex(link));
        m.put("editorSuggestWidget-focusHighlightForeground", hex(link));
        m.put("quickInput-background", hex(widgetBg));
        m.put("quickInput-foreground", hex(fg));
        m.put("quickInputList-focusBackground", hex(listSelBg));
        m.put("quickInputList-focusForeground", hex(listSelFg));
        m.put("menu-background", hex(widgetBg));
        m.put("menu-foreground", hex(fg));
        m.put("menu-border", hex(border));
        m.put("menu-selectionBackground", hex(listSelBg));
        m.put("menu-selectionForeground", hex(listSelFg));
        m.put("menu-separatorBackground", hex(border));
        m.put("textCodeBlock-background", hex(dark ? lighten(bg, 0.08f) : darken(bg, 0.05f)));
        m.put("textLink-foreground", hex(link));
        m.put("textLink-activeForeground", hex(link));

        // 입력
        m.put("input-background", hex(inputBg));
        m.put("input-foreground", hex(fg));
        m.put("input-border", hex(border));
        m.put("input-placeholderForeground", hex(disabled));
        m.put("inputValidation-errorBorder", hex(error()));
        m.put("inputValidation-infoBorder", hex(info()));
        m.put("checkbox-background", hex(inputBg));
        m.put("checkbox-border", hex(border));
        m.put("dropdown-background", hex(inputBg));
        m.put("dropdown-foreground", hex(fg));
        m.put("dropdown-border", hex(border));

        // 버튼
        m.put("button-background", hex(buttonBg));
        m.put("button-foreground", hex(buttonFg));
        m.put("button-border", hex(border));
        m.put("button-hoverBackground", hex(dark ? lighten(buttonBg, 0.08f) : darken(buttonBg, 0.08f)));
        m.put("button-secondaryBackground", hex(dark ? lighten(bg, 0.1f) : darken(bg, 0.07f)));
        m.put("button-secondaryForeground", hex(fg));
        m.put("button-secondaryHoverBackground", hex(dark ? lighten(bg, 0.15f) : darken(bg, 0.12f)));

        // 목록 / 트리
        m.put("list-activeSelectionBackground", hex(listSelBg));
        m.put("list-activeSelectionForeground", hex(listSelFg));
        m.put("list-inactiveSelectionBackground", hex(mix(listSelBg, bg, 0.45f)));
        m.put("list-inactiveSelectionForeground", hex(fg));
        m.put("list-hoverBackground", hex(hover));
        m.put("list-dropBackground", hex(alpha(focus, 0.25f)));
        m.put("list-errorForeground", hex(error()));
        m.put("tree-indentGuidesStroke", hex(mix(fg, bg, 0.7f)));
        m.put("tree-inactiveIndentGuidesStroke", hex(mix(fg, bg, 0.82f)));

        // 스크롤바
        m.put("scrollbarSlider-background", hex(scrollbar));
        m.put("scrollbarSlider-hoverBackground", hex(alpha(fg, dark ? 0.34f : 0.38f)));
        m.put("scrollbarSlider-activeBackground", hex(alpha(fg, dark ? 0.45f : 0.5f)));
        m.put("minimapSlider-background", hex(alpha(fg, 0.12f)));
        m.put("minimapSlider-hoverBackground", hex(alpha(fg, 0.2f)));
        m.put("minimapSlider-activeBackground", hex(alpha(fg, 0.28f)));

        // diff / git
        Color added = new Color(dark ? 0x3A7D4E : 0x4CAF50);
        Color removed = new Color(dark ? 0x9A4B4B : 0xE57373);
        Color modified = new Color(dark ? 0x4A6FA5 : 0x64B5F6);
        m.put("diffEditor-insertedLineBackground", hex(alpha(added, 0.18f)));
        m.put("diffEditor-insertedTextBackground", hex(alpha(added, 0.3f)));
        m.put("diffEditor-removedLineBackground", hex(alpha(removed, 0.18f)));
        m.put("diffEditor-removedTextBackground", hex(alpha(removed, 0.3f)));
        m.put("editorGutter-addedBackground", hex(added));
        m.put("editorGutter-deletedBackground", hex(removed));
        m.put("editorGutter-modifiedBackground", hex(modified));
        m.put("minimapGutter-addedBackground", hex(added));
        m.put("minimapGutter-deletedBackground", hex(removed));
        m.put("minimapGutter-modifiedBackground", hex(modified));
        m.put("gitDecoration-addedResourceForeground", hex(added));
        m.put("gitDecoration-deletedResourceForeground", hex(removed));
        m.put("git-blame-editorDecorationForeground", hex(disabled));

        // peek view
        m.put("peekView-border", hex(focus));
        m.put("peekViewEditor-background", hex(dark ? darken(editorBg, 0.02f) : darken(editorBg, 0.02f)));
        m.put("peekViewEditorGutter-background", hex(editorBg));
        m.put("peekViewTitle-background", hex(widgetBg));
        m.put("peekViewTitleLabel-foreground", hex(fg));

        // 차트
        m.put("charts-blue", hex(new Color(dark ? 0x5B9BD5 : 0x1F77B4)));
        m.put("charts-green", hex(new Color(dark ? 0x6AAE6A : 0x2CA02C)));
        m.put("charts-orange", hex(new Color(dark ? 0xD98E4A : 0xFF7F0E)));
        m.put("charts-purple", hex(new Color(dark ? 0xA383C8 : 0x9467BD)));
        m.put("charts-red", hex(new Color(dark ? 0xD16A6A : 0xD62728)));
        m.put("charts-yellow", hex(new Color(dark ? 0xD6B65C : 0xBCA136)));
        m.put("terminal-ansiCyan", hex(new Color(dark ? 0x4EC9B0 : 0x0598BC)));
        m.put("terminal-ansiBrightMagenta", hex(new Color(dark ? 0xD670D6 : 0xBC05BC)));

        // 심볼 아이콘 색 (자동완성 목록)
        String cls = hex(new Color(dark ? 0xEE9D28 : 0xD67E00));
        String fn = hex(new Color(dark ? 0xB180D7 : 0x652D90));
        String var = hex(new Color(dark ? 0x75BEFF : 0x0070C1));
        String kw = hex(new Color(dark ? 0xCC7832 : 0x0033B3));
        m.put("symbolIcon-classForeground", cls);
        m.put("symbolIcon-interfaceForeground", cls);
        m.put("symbolIcon-enumeratorForeground", cls);
        m.put("symbolIcon-typeParameterForeground", cls);
        m.put("symbolIcon-functionForeground", fn);
        m.put("symbolIcon-methodForeground", fn);
        m.put("symbolIcon-fieldForeground", var);
        m.put("symbolIcon-propertyForeground", var);
        m.put("symbolIcon-variableForeground", var);
        m.put("symbolIcon-constantForeground", var);
        m.put("symbolIcon-keywordForeground", kw);
        m.put("symbolIcon-namespaceForeground", hex(fg));
        m.put("symbolIcon-textForeground", hex(fg));
        m.put("symbolIcon-snippetForeground", hex(fg));

        return m;
    }

    // ---------- IDE 색 읽기 (실패하면 안전한 기본값) ----------

    private static @Nullable EditorColorsScheme scheme() {
        try {
            return EditorColorsManager.getInstance().getGlobalScheme();
        } catch (Throwable t) {
            return null;
        }
    }

    private static Color panelBg() {
        Color c = ui("Panel.background");
        return c != null ? c : new Color(0x3C3F41);
    }

    private static Color fg() {
        Color c = ui("Label.foreground");
        return c != null ? c : (luminance(panelBg()) < 0.5 ? new Color(0xBBBBBB) : new Color(0x1D1D1D));
    }

    private static Color border() {
        Color c = ui("Component.borderColor");
        if (c == null) c = ui("Separator.separatorColor");
        if (c == null) c = JBColor.border();
        return c != null ? c : mix(fg(), panelBg(), 0.65f);
    }

    private static Color editorBg() {
        EditorColorsScheme s = scheme();
        Color c = s == null ? null : s.getDefaultBackground();
        return c != null ? c : panelBg();
    }

    private static Color editorFg() {
        EditorColorsScheme s = scheme();
        Color c = s == null ? null : s.getDefaultForeground();
        return c != null ? c : fg();
    }

    private static Color selectionBg() {
        Color c = ui("EditorPane.selectionBackground");
        if (c == null) c = ui("TextArea.selectionBackground");
        return c != null ? c : alpha(focusColor(), 0.35f);
    }

    private static Color listSelectionBg() {
        Color c = ui("List.selectionBackground");
        return c != null ? c : focusColor();
    }

    private static Color listSelectionFg() {
        Color c = ui("List.selectionForeground");
        return c != null ? c : contrastOn(listSelectionBg());
    }

    private static Color inputBg() {
        Color c = ui("TextField.background");
        return c != null ? c : (isDark() ? lighten(panelBg(), 0.06f) : Color.WHITE);
    }

    private static Color buttonBg() {
        Color c = ui("Button.startBackground");
        if (c == null) c = ui("Button.background");
        return c != null ? c : focusColor();
    }

    private static Color buttonFg() {
        Color c = ui("Button.foreground");
        return c != null ? c : fg();
    }

    private static Color linkFg() {
        Color c = ui("Link.activeForeground");
        if (c == null) c = ui("Component.linkColor");
        return c != null ? c : new Color(isDark() ? 0x589DF6 : 0x2470B3);
    }

    private static Color focusColor() {
        Color c = ui("Component.focusColor");
        if (c == null) c = ui("Component.focusedBorderColor");
        return c != null ? c : new Color(0x3574F0);
    }

    private static Color error() {
        return new Color(isDark() ? 0xE06C75 : 0xC5221F);
    }

    private static Color warning() {
        return new Color(isDark() ? 0xD9A343 : 0xA6730A);
    }

    private static Color info() {
        return new Color(isDark() ? 0x589DF6 : 0x2470B3);
    }

    private static @Nullable Color ui(String key) {
        try {
            return UIManager.getColor(key);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------- 색 계산 ----------

    private static double luminance(Color c) {
        return (0.2126 * c.getRed() + 0.7152 * c.getGreen() + 0.0722 * c.getBlue()) / 255.0;
    }

    private static Color contrastOn(Color bg) {
        return luminance(bg) < 0.5 ? Color.WHITE : new Color(0x1D1D1D);
    }

    private static Color mix(Color a, Color b, float t) {
        t = Math.max(0, Math.min(1, t));
        return new Color(
                Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private static Color lighten(Color c, float t) {
        return mix(c, Color.WHITE, t);
    }

    private static Color darken(Color c, float t) {
        return mix(c, Color.BLACK, t);
    }

    private static Color alpha(Color c, float a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(),
                Math.round(Math.max(0, Math.min(1, a)) * 255));
    }

    private static String hex(Color c) {
        if (c.getAlpha() >= 255) {
            return String.format(Locale.ROOT, "#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
        }
        // 소수점 기호가 쉼표인 로케일에서 CSS 가 깨지지 않게 ROOT 로 씁니다.
        return String.format(Locale.ROOT, "rgba(%d,%d,%d,%.3f)",
                c.getRed(), c.getGreen(), c.getBlue(), c.getAlpha() / 255.0);
    }

    private static String quoteFamily(@NotNull String family) {
        return family.indexOf(' ') >= 0 ? "\"" + family + "\"" : family;
    }
}
