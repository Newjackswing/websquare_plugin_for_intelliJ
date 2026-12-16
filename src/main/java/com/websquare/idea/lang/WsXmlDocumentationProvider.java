package com.websquare.idea.lang;

import com.intellij.lang.documentation.AbstractDocumentationProvider;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlAttribute;
import com.intellij.psi.xml.XmlTag;
import com.websquare.idea.meta.WsComponent;
import com.websquare.idea.meta.WsEvent;
import com.websquare.idea.meta.WsMetaService;
import com.websquare.idea.meta.WsProperty;
import org.jetbrains.annotations.Nullable;

/** Ctrl+Q 로 컴포넌트/속성 설명을 보여줍니다. */
public class WsXmlDocumentationProvider extends AbstractDocumentationProvider {

    @Override
    public @Nullable String generateDoc(PsiElement element, @Nullable PsiElement original) {
        PsiElement ctx = original != null ? original : element;
        if (ctx == null || !WsXmlUtil.isWebSquareXml(ctx.getContainingFile())) return null;

        WsMetaService meta = WsMetaService.getInstance();

        XmlAttribute attr = PsiTreeUtil.getParentOfType(ctx, XmlAttribute.class, false);
        if (attr != null) {
            XmlTag tag = attr.getParent();
            WsComponent c = meta.byTagName(tag == null ? null : tag.getLocalName());
            if (c == null) return null;
            WsProperty p = c.property(attr.getName());
            if (p != null) return renderProperty(c, p);
            for (WsEvent ev : c.events) {
                if (ev.name.equals(attr.getName())) return renderEvent(c, ev);
            }
            return null;
        }

        XmlTag tag = PsiTreeUtil.getParentOfType(ctx, XmlTag.class, false);
        if (tag != null) {
            WsComponent c = meta.byTagName(tag.getLocalName());
            if (c != null) return renderComponent(c);
        }
        return null;
    }

    private static String renderComponent(WsComponent c) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class='definition'><pre><b>").append(esc(c.display))
                .append("</b> &lt;").append(esc(c.id)).append("&gt;</pre></div>");
        sb.append("<div class='content'>");
        if (c.deprecated) sb.append("<p><b>Deprecated</b></p>");
        if (c.summary != null) sb.append("<p>").append(nl2br(c.summary)).append("</p>");
        if (c.description != null && !c.description.equals(c.summary)) {
            sb.append("<p>").append(nl2br(c.description)).append("</p>");
        }
        sb.append("</div>");
        sb.append("<table class='sections'>");
        row(sb, "분류", c.category == null ? "-" : esc(c.category));
        row(sb, "컨테이너", c.container ? "예" : "아니오");
        row(sb, "네임스페이스", c.namespaceUri == null ? "-" : esc(c.namespaceUri));
        row(sb, "속성", c.properties.size() + "개");
        row(sb, "이벤트", c.events.size() + "개");
        if (!c.parents.isEmpty()) row(sb, "부모", esc(String.join(", ", c.parents)));
        sb.append("</table>");
        return sb.toString();
    }

    private static String renderProperty(WsComponent c, WsProperty p) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class='definition'><pre>").append(esc(c.id)).append(" / <b>")
                .append(esc(p.name)).append("</b>");
        if (p.type != null) sb.append(" : ").append(esc(p.type));
        sb.append("</pre></div>");
        if (p.description != null) {
            sb.append("<div class='content'><p>").append(nl2br(p.description)).append("</p></div>");
        }
        sb.append("<table class='sections'>");
        row(sb, "필수", p.required ? "예" : "아니오");
        if (p.defaultValue != null) row(sb, "기본값", esc(p.defaultValue));
        if (!p.options.isEmpty()) row(sb, "가능한 값", esc(String.join(", ", p.options)));
        sb.append("</table>");
        return sb.toString();
    }

    private static String renderEvent(WsComponent c, WsEvent ev) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class='definition'><pre>").append(esc(c.id)).append(" / <b>")
                .append(esc(ev.name)).append("</b> (event)</pre></div>");
        if (ev.description != null) {
            sb.append("<div class='content'><p>").append(nl2br(ev.description)).append("</p></div>");
        }
        return sb.toString();
    }

    private static void row(StringBuilder sb, String k, String v) {
        sb.append("<tr><td valign='top' class='section'><p>").append(k)
                .append("</p></td><td valign='top'>").append(v).append("</td></tr>");
    }

    private static String esc(@Nullable String s) {
        return s == null ? "" : StringUtil.escapeXmlEntities(s);
    }

    /** WebSquareConfig.xml 의 설명은 줄바꿈과 " | " 구분자를 씁니다. */
    private static String nl2br(String s) {
        return esc(s).replace("\n", "<br/>").replace(" | ", "<br/>");
    }
}
