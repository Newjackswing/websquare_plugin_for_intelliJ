package com.websquare.idea.js;

import com.intellij.codeInsight.completion.*;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.editor.Document;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JS 코드에서 WebSquare.* 와 $p.* 경로를 자동완성합니다.
 * tern 정의를 직접 읽으므로 .d.ts 생성 없이도 동작합니다.
 *
 * 컴포넌트 인스턴스(grid1.getRowData 등)는 변수 타입 추론이 필요해
 * 생성된 websquare.d.ts 쪽(IDE 의 JS 엔진)에 맡깁니다.
 */
public class WsJsCompletionContributor extends CompletionContributor {

    /** 커서 앞의 "WebSquare.uiplugin." 같은 경로를 잡아냅니다. */
    private static final Pattern PATH_BEFORE =
            Pattern.compile("(?:^|[^\\w$.])((?:WebSquare|\\$p)(?:\\.[A-Za-z_$][\\w$]*)*)\\.$");

    public WsJsCompletionContributor() {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new CompletionProvider<>() {
            @Override
            protected void addCompletions(@NotNull CompletionParameters parameters,
                                          @NotNull ProcessingContext context,
                                          @NotNull CompletionResultSet result) {
                String path = pathBeforeCaret(
                        parameters.getEditor().getDocument(), parameters.getOffset());
                if (path == null) return;

                WsJsApiService api = WsJsApiService.getInstance();
                Map<String, Object> node = api.resolve(path);
                if (node == null || node.isEmpty()) return;

                for (Map.Entry<String, Object> e : node.entrySet()) {
                    String k = e.getKey();
                    if (k.startsWith("!")) continue;

                    String type = null;
                    String doc = null;
                    if (e.getValue() instanceof String s) {
                        type = s;
                    } else {
                        Map<String, Object> m = Json.asMap(e.getValue());
                        if (m != null) {
                            type = Json.asString(m.get("!type"));
                            doc = Json.asString(m.get("!doc"));
                        }
                    }
                    boolean isFn = type != null && type.startsWith("fn(");

                    LookupElementBuilder b = LookupElementBuilder.create(k)
                            .withIcon(isFn ? AllIcons.Nodes.Method : AllIcons.Nodes.Field)
                            .withTypeText(isFn ? shortSig(type) : "", true)
                            .withTailText(doc == null ? "" : "  " + firstLine(doc), true);
                    if (isFn) {
                        b = b.withInsertHandler((ctx, item) -> {
                            ctx.getDocument().insertString(ctx.getTailOffset(), "()");
                            ctx.getEditor().getCaretModel()
                                    .moveToOffset(ctx.getTailOffset() - 1);
                        });
                    }
                    result.addElement(b);
                }
            }
        });
    }

    static @Nullable String pathBeforeCaret(Document doc, int offset) {
        int lineStart = doc.getLineStartOffset(doc.getLineNumber(offset));
        // 식별자 부분은 접두사로 처리되므로 뒤로 되감아 '.' 위치를 찾습니다.
        int i = offset;
        while (i > lineStart) {
            char c = doc.getCharsSequence().charAt(i - 1);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '$') i--;
            else break;
        }
        String head = doc.getCharsSequence().subSequence(lineStart, i).toString();
        Matcher m = PATH_BEFORE.matcher(head);
        return m.find() ? m.group(1) : null;
    }

    private static String shortSig(String ternType) {
        int open = ternType.indexOf('(');
        int close = ternType.lastIndexOf(')');
        if (open < 0 || close <= open) return "";
        String inner = ternType.substring(open + 1, close);
        return inner.isBlank() ? "()" : "(" + inner + ")";
    }

    private static String firstLine(String s) {
        String t = s.replace('\n', ' ').replace('\r', ' ').trim();
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }
}
