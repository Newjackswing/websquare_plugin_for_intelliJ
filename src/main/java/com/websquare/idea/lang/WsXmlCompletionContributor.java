package com.websquare.idea.lang;

import com.intellij.codeInsight.completion.*;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlAttribute;
import com.intellij.psi.xml.XmlAttributeValue;
import com.intellij.psi.xml.XmlTag;
import com.intellij.util.ProcessingContext;
import com.websquare.idea.meta.WsComponent;
import com.websquare.idea.meta.WsEvent;
import com.websquare.idea.meta.WsMetaService;
import com.websquare.idea.meta.WsProperty;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.HashSet;
import java.util.Set;

/**
 * WebSquare 화면 XML 에서 컴포넌트 태그 / 속성 / 속성값을 자동완성합니다.
 * 정의는 WebSquareConfig.xml 에서 읽습니다.
 */
public class WsXmlCompletionContributor extends CompletionContributor {

    public WsXmlCompletionContributor() {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new CompletionProvider<>() {
            @Override
            protected void addCompletions(@NotNull CompletionParameters parameters,
                                          @NotNull ProcessingContext context,
                                          @NotNull CompletionResultSet result) {
                PsiElement pos = parameters.getPosition();
                if (!WsXmlUtil.isWebSquareXml(pos.getContainingFile())) return;

                WsMetaService meta = WsMetaService.getInstance();
                if (meta.components().isEmpty()) return;

                XmlAttributeValue attrValue =
                        PsiTreeUtil.getParentOfType(pos, XmlAttributeValue.class, false);
                if (attrValue != null) {
                    addAttributeValues(attrValue, meta, result);
                    return;
                }

                XmlAttribute attr =
                        PsiTreeUtil.getParentOfType(pos, XmlAttribute.class, false);
                if (attr != null) {
                    addAttributeNames(attr.getParent(), meta, result);
                    return;
                }

                XmlTag tag = PsiTreeUtil.getParentOfType(pos, XmlTag.class, false);
                if (tag != null) {
                    // 태그 이름 위치인지(속성 영역이 아닌지) 간단히 확인
                    int offset = parameters.getOffset();
                    int nameEnd = tag.getTextRange().getStartOffset()
                            + 1 + tag.getName().length();
                    if (offset <= nameEnd + 1) {
                        addTagNames(tag, meta, result);
                    } else {
                        addAttributeNames(tag, meta, result);
                    }
                }
            }
        });
    }

    private static void addTagNames(XmlTag tag, WsMetaService meta,
                                    CompletionResultSet result) {
        WsComponent parent = meta.byTagName(
                tag.getParentTag() == null ? null : tag.getParentTag().getLocalName());
        for (WsComponent c : meta.components().values()) {
            if (!c.visible) continue;
            // 부모 제약이 있는 컴포넌트는 맞는 자리에서만 제안
            if (!c.parents.isEmpty()) {
                if (parent == null || !c.parents.contains(parent.id)) continue;
            }
            String prefix = c.preferredPrefix();
            String lookup = prefix.isEmpty() ? c.id : prefix + ":" + c.id;
            LookupElementBuilder b = LookupElementBuilder.create(lookup)
                    .withPresentableText(lookup)
                    .withTypeText(c.category == null ? c.display : c.category, true)
                    .withIcon(icon(c))
                    .withTailText(c.summary == null ? "" : "  " + firstLine(c.summary), true)
                    .withStrikeoutness(c.deprecated)
                    .withInsertHandler((ctx, item) -> {
                        // 필수 속성 중 id 가 있으면 id="" 까지 넣고 커서를 안에 둡니다.
                        if (c.property("id") != null) {
                            ctx.getDocument().insertString(ctx.getTailOffset(), " id=\"\"");
                            ctx.getEditor().getCaretModel()
                                    .moveToOffset(ctx.getTailOffset() - 1);
                        }
                    });
            result.addElement(b);
        }
    }

    private static void addAttributeNames(@Nullable XmlTag tag, WsMetaService meta,
                                          CompletionResultSet result) {
        if (tag == null) return;
        WsComponent c = meta.byTagName(tag.getLocalName());
        if (c == null) return;

        Set<String> already = new HashSet<>();
        for (XmlAttribute a : tag.getAttributes()) {
            if (a.getName() != null) already.add(a.getName());
        }

        for (WsProperty p : c.properties) {
            if (already.contains(p.name)) continue;
            result.addElement(LookupElementBuilder.create(p.name)
                    .withTypeText(p.type == null ? "" : p.type, true)
                    .withBoldness(p.required)
                    .withTailText(p.description == null ? "" : "  " + firstLine(p.description), true)
                    .withInsertHandler((ctx, item) -> {
                        ctx.getDocument().insertString(ctx.getTailOffset(), "=\"\"");
                        ctx.getEditor().getCaretModel().moveToOffset(ctx.getTailOffset() - 1);
                    }));
        }
        for (WsEvent ev : c.events) {
            if (already.contains(ev.name)) continue;
            result.addElement(LookupElementBuilder.create(ev.name)
                    .withTypeText("event", true)
                    .withTailText(ev.description == null ? "" : "  " + firstLine(ev.description), true)
                    .withInsertHandler((ctx, item) -> {
                        ctx.getDocument().insertString(ctx.getTailOffset(), "=\"\"");
                        ctx.getEditor().getCaretModel().moveToOffset(ctx.getTailOffset() - 1);
                    }));
        }
    }

    private static void addAttributeValues(XmlAttributeValue value, WsMetaService meta,
                                           CompletionResultSet result) {
        XmlAttribute attr = PsiTreeUtil.getParentOfType(value, XmlAttribute.class);
        if (attr == null) return;
        XmlTag tag = attr.getParent();
        WsComponent c = meta.byTagName(tag == null ? null : tag.getLocalName());
        if (c == null) return;
        WsProperty p = c.property(attr.getName());
        if (p == null) return;

        for (String opt : p.options) {
            result.addElement(LookupElementBuilder.create(opt)
                    .withTypeText(p.type, true));
        }
        if (p.options.isEmpty() && "boolean".equalsIgnoreCase(p.type)) {
            result.addElement(LookupElementBuilder.create("true"));
            result.addElement(LookupElementBuilder.create("false"));
        }
        if ("styleclass".equalsIgnoreCase(p.type)) {
            addCssClasses(value, result);
        }
    }

    /**
     * class 속성에는 화면에 적용된 CSS(스킨, config.xml, xml-stylesheet)의
     * 클래스를 제안합니다. 목록이 매우 클 수 있어 접두사로 걸러 100개까지만 넣습니다.
     */
    private static void addCssClasses(XmlAttributeValue value, CompletionResultSet result) {
        var vf = value.getContainingFile() == null
                ? null : value.getContainingFile().getVirtualFile();
        if (vf == null) return;

        String typed = result.getPrefixMatcher().getPrefix();
        // class="a b c" 형태이므로 마지막 낱말만 비교합니다.
        int sp = Math.max(typed.lastIndexOf(' '), typed.lastIndexOf('\t'));
        String word = sp >= 0 ? typed.substring(sp + 1) : typed;
        String lower = word.toLowerCase(java.util.Locale.ROOT);

        int added = 0;
        for (String name : WsCssClassCache.classNames(vf)) {
            if (!lower.isEmpty() && !name.toLowerCase(java.util.Locale.ROOT).contains(lower)) {
                continue;
            }
            result.addElement(LookupElementBuilder.create(name)
                    .withTypeText("css", true)
                    .withIcon(com.intellij.icons.AllIcons.Xml.Css_class));
            if (++added >= 100) break;
        }
    }

    private static @Nullable Icon icon(WsComponent c) {
        return c.container
                ? com.intellij.icons.AllIcons.Nodes.Folder
                : com.intellij.icons.AllIcons.Nodes.Tag;
    }

    static String firstLine(String s) {
        String t = s.replace('\n', ' ').replace('\r', ' ').trim();
        return t.length() > 90 ? t.substring(0, 90) + "…" : t;
    }
}
