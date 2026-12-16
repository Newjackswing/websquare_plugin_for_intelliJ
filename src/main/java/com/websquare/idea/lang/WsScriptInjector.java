package com.websquare.idea.lang;

import com.intellij.lang.Language;
import com.intellij.lang.injection.MultiHostInjector;
import com.intellij.lang.injection.MultiHostRegistrar;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.xml.XmlElementType;
import com.intellij.psi.xml.XmlTokenType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.xml.XmlTag;
import com.intellij.psi.xml.XmlText;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * 화면 XML 의 {@code <script>} 본문을 JavaScript 로 선언합니다.
 *
 * 이렇게 하면 그 영역이 IntelliJ 의 진짜 JS 에디터가 됩니다. 자동완성,
 * 정의로 이동, 검사, 포맷, Ctrl+Z 가 플랫폼 기능 그대로 동작하고,
 * 플러그인이 글을 따로 옮겨 적거나 동기화할 필요가 없습니다.
 *
 * CDATA 가 여러 조각으로 나뉜 경우({@code ]]><![CDATA[})에도 조각들을 차례로
 * 넣어 하나의 JS 문서로 이어 줍니다.
 *
 * JavaScript 플러그인이 있을 때만 등록됩니다(websquare-js.xml).
 */
public final class WsScriptInjector implements MultiHostInjector {

    private static final String OPEN = "<![CDATA[";
    private static final String CLOSE = "]]>";

    @Override
    public void getLanguagesToInject(@NotNull MultiHostRegistrar registrar,
                                     @NotNull PsiElement context) {
        if (!(context instanceof XmlText text)) return;
        // 인터페이스 XmlText 는 호스트가 아니고 구현 클래스가 호스트입니다.
        if (!(context instanceof PsiLanguageInjectionHost host)) return;

        XmlTag tag = text.getParentTag();
        if (tag == null || !"script".equals(WsXmlUtil.localName(tag))) return;

        // src 로 불러오는 스크립트는 본문이 없습니다.
        if (tag.getAttributeValue("src") != null) return;

        // 타입을 적었다면 자바스크립트인지 확인합니다.
        String type = tag.getAttributeValue("type");
        if (type != null && !type.isBlank() && !isJavaScript(type)) return;

        if (!WsXmlUtil.isWebSquareXml(context.getContainingFile())) return;

        Language js = Language.findLanguageByID("JavaScript");
        if (js == null) return;

        // 본문 전체를 문자열로 뜨지 않고 노드 위치로 범위를 구합니다.
        // getText() 는 CDATA 를 통째로 복사합니다. 스크립트가 수십만 자면
        // 인젝션이 다시 걸릴 때마다 그만큼 복사해 편집이 느려집니다.
        List<TextRange> ranges = nodeRanges(text);
        if (ranges.isEmpty()) return;

        registrar.startInjecting(js);
        for (TextRange r : ranges) {
            registrar.addPlace(null, null, host, r);
        }
        registrar.doneInjecting();
    }

    @Override
    public @NotNull List<? extends Class<? extends PsiElement>> elementsToInjectIn() {
        return List.of(XmlText.class);
    }

    private static boolean isJavaScript(@NotNull String type) {
        String t = type.trim().toLowerCase(java.util.Locale.ROOT);
        return t.equals("text/javascript") || t.equals("javascript")
                || t.equals("application/javascript") || t.equals("module")
                || t.equals("text/ecmascript") || t.equals("application/ecmascript");
    }

    /**
     * 넣을 범위를 노드 위치에서 구합니다(문자열 복사 없음).
     *
     * XmlText 아래의 CDATA 노드마다 여는 표시와 닫는 표시 사이를 씁니다.
     * CDATA 가 없으면 전체를 쓰되, 엔티티가 섞였으면 넣지 않습니다.
     */
    public static List<TextRange> nodeRanges(@NotNull XmlText text) {
        ASTNode node = text.getNode();
        if (node == null) return List.of();
        int base = text.getTextRange().getStartOffset();
        List<TextRange> out = new ArrayList<>(2);
        boolean sawCdata = false;
        for (ASTNode child = node.getFirstChildNode(); child != null; child = child.getTreeNext()) {
            if (child.getElementType() != XmlElementType.XML_CDATA) continue;
            sawCdata = true;
            int from = -1;
            int to = -1;
            for (ASTNode part = child.getFirstChildNode(); part != null; part = part.getTreeNext()) {
                IElementType type = part.getElementType();
                if (type == XmlTokenType.XML_CDATA_START) {
                    from = part.getTextRange().getEndOffset();
                } else if (type == XmlTokenType.XML_CDATA_END) {
                    to = part.getTextRange().getStartOffset();
                }
            }
            if (from < 0) from = child.getTextRange().getStartOffset();
            if (to < 0) to = child.getTextRange().getEndOffset();
            if (to > from) out.add(new TextRange(from - base, to - base));
        }
        if (!sawCdata) {
            // CDATA 없이 바로 쓴 경우. 엔티티가 섞여 있으면 위치가 어긋나므로 뺍니다.
            for (ASTNode child = node.getFirstChildNode(); child != null; child = child.getTreeNext()) {
                if (child.getElementType() == XmlTokenType.XML_CHAR_ENTITY_REF) return List.of();
            }
            int length = text.getTextLength();
            if (length > 0) out.add(new TextRange(0, length));
        }
        return out;
    }

    /**
     * 넣을 범위. CDATA 가 있으면 그 안쪽들만, 없으면 전체입니다.
     * 정규식을 쓰지 않습니다 — 스크립트 본문은 수십만 자가 될 수 있고,
     * 자바 정규식은 반복 구간에서 재귀를 써 StackOverflow 가 납니다.
     */
    public static List<TextRange> contentRanges(@NotNull String raw) {
        List<TextRange> out = new ArrayList<>(2);
        int at = 0;
        while (true) {
            int open = raw.indexOf(OPEN, at);
            if (open < 0) break;
            int from = open + OPEN.length();
            int close = raw.indexOf(CLOSE, from);
            int to = close < 0 ? raw.length() : close;
            if (to > from) out.add(new TextRange(from, to));
            if (close < 0) break;
            at = close + CLOSE.length();
        }
        if (out.isEmpty() && !raw.isBlank()) {
            // CDATA 없이 바로 쓴 경우. 엔티티가 섞여 있으면 넣지 않습니다
            // (글자 위치가 어긋나 엉뚱한 곳을 가리킵니다).
            if (raw.indexOf('&') < 0 && raw.indexOf('<') < 0) {
                out.add(new TextRange(0, raw.length()));
            }
        }
        return out;
    }
}
