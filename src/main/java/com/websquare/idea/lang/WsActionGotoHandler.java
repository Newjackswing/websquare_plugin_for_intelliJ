package com.websquare.idea.lang;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlAttribute;
import com.intellij.psi.xml.XmlAttributeValue;
import com.intellij.psi.xml.XmlTag;
import com.websquare.idea.web.WsAutoLink;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code <w2:submission>} 에서 Ctrl+클릭 하면 그 요청을 받는 컨트롤러로 갑니다.
 *
 * {@code action} 값에서든 {@code id} 값에서든 같은 곳으로 갑니다. 쓰는 사람은
 * "이 서브미션이 어디로 가는가"를 알고 싶을 뿐이고, id 에서 눌렀다고 제자리에
 * 머무르는 건 도움이 안 됩니다.
 *
 * 찾는 일은 {@link WsAutoLink#findActionTarget} 에 맡깁니다 — 자동 연결과 같은
 * 탐색이라 한쪽만 되는 일이 없습니다. 그 탐색은 낱말 인덱스를 뒤지고 후보 파일을
 * 읽으므로, Ctrl 을 누른 채 마우스를 움직일 때마다 되풀이하지 않도록 결과를
 * 담아 둡니다. 플랫폼은 클릭할 때뿐 아니라 밑줄을 그릴 때도 이 메서드를
 * 부릅니다.
 */
public final class WsActionGotoHandler implements GotoDeclarationHandler {

    /** action → 찾은 자리. 없으면 담지 않습니다(프로젝트가 자라는 중일 수 있습니다). */
    private static final Map<String, WsAutoLink.Hit> FOUND = new ConcurrentHashMap<>();

    @Override
    public PsiElement @Nullable [] getGotoDeclarationTargets(@Nullable PsiElement source,
                                                             int offset,
                                                             Editor editor) {
        if (source == null) return null;
        Project project = source.getProject();
        if (DumbService.isDumb(project)) return null;

        PsiFile psi = source.getContainingFile();
        if (psi == null || !WsXmlUtil.isWebSquareXml(psi)) return null;

        String action = actionAt(source);
        if (action == null || action.isBlank()) return null;

        WsAutoLink.Hit hit = FOUND.get(action);
        if (hit == null || !hit.file().isValid()) {
            hit = WsAutoLink.findActionTarget(project, action);
            if (hit == null) return null;
            FOUND.put(action, hit);
        }

        PsiFile target = PsiManager.getInstance(project).findFile(hit.file());
        if (target == null) return null;
        PsiElement at = target.findElementAt(clamp(hit.offset(), target.getTextLength()));
        return new PsiElement[]{at != null ? at : target};
    }

    /** 커서가 submission 의 action 이나 id 값 안에 있으면 그 action 값. */
    private static @Nullable String actionAt(@NotNull PsiElement source) {
        XmlAttributeValue value = PsiTreeUtil.getParentOfType(source, XmlAttributeValue.class, false);
        if (value == null) return null;
        XmlAttribute attr = PsiTreeUtil.getParentOfType(value, XmlAttribute.class, false);
        if (attr == null) return null;
        String name = attr.getName();
        if (!"action".equals(name) && !"id".equals(name)) return null;

        XmlTag tag = attr.getParent();
        if (tag == null || !"submission".equals(WsXmlUtil.localName(tag))) return null;

        String action = tag.getAttributeValue("action");
        if (action == null) return null;
        String url = action.trim();
        int q = url.indexOf('?');
        if (q >= 0) url = url.substring(0, q);
        // 표현식으로 만든 주소는 글자로 맞출 수 없습니다.
        if (url.isBlank() || url.contains("$") || url.contains("{")) return null;
        return url;
    }

    private static int clamp(int offset, int length) {
        if (offset < 0) return 0;
        return Math.min(offset, Math.max(length - 1, 0));
    }

    /** 프로젝트가 바뀌어 묵은 자리를 들고 있을 때. */
    public static void clearCache() {
        FOUND.clear();
    }
}
