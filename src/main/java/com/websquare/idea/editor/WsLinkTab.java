package com.websquare.idea.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.fileEditor.impl.text.PsiAwareTextEditorProvider;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.util.ui.JBUI;
import com.websquare.idea.web.WsLinks;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionListener;

/**
 * 연결한 파일 하나를 보여 주는 탭.
 *
 * 그 파일을 <b>IntelliJ 에디터</b>로 그대로 띄웁니다. 자동완성·정의로 이동·
 * 파라미터 힌트·포맷·검사·리팩터링이 플랫폼 기능 그대로 동작합니다.
 *
 * 연결하지 않은 탭은 만들지 않습니다. 연결은 {@code + 연결} 탭에서 합니다.
 */
public final class WsLinkTab implements Disposable {

    private final Project project;
    private final VirtualFile file;
    private final WsLinks.Tab tab;
    private final Runnable onUnlink;

    private final JBPanel<?> root = new JBPanel<>(new BorderLayout());
    private @Nullable TextEditor editor;

    public WsLinkTab(@NotNull Project project, @NotNull VirtualFile screen,
                     @NotNull WsLinks.Tab tab, @NotNull VirtualFile file,
                     @NotNull Runnable onUnlink, @NotNull Disposable parent) {
        this.project = project;
        this.file = file;
        this.tab = tab;
        this.onUnlink = onUnlink;
        Disposer.register(parent, this);

        TextEditor e = (TextEditor) new PsiAwareTextEditorProvider().createEditor(project, file);
        Disposer.register(this, e);
        editor = e;

        root.add(header(screen), BorderLayout.NORTH);
        root.add(e.getComponent(), BorderLayout.CENTER);
    }

    public @NotNull JComponent getComponent() {
        return root;
    }

    public @Nullable JComponent getPreferredFocusedComponent() {
        TextEditor e = editor;
        return e == null ? root : e.getPreferredFocusedComponent();
    }

    /** 이 탭에서 플랫폼 액션이 대상으로 삼아야 할 에디터. */
    public @Nullable com.intellij.openapi.editor.Editor getEditor() {
        TextEditor e = editor;
        return e == null ? null : e.getEditor();
    }

    private JComponent header(@NotNull VirtualFile screen) {
        JBPanel<?> bar = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(1)));
        JBLabel path = new JBLabel(relative(project, file));
        path.setToolTipText(tab.label() + " — " + file.getPath());
        bar.add(path);

        ActionLink open = new ActionLink("새 창에서 열기", (ActionListener) e ->
                FileEditorManager.getInstance(project).openFile(file, true));
        open.setToolTipText("이 파일을 편집기 탭으로 따로 엽니다");
        bar.add(open);

        ActionLink unlink = new ActionLink("연결 해제", (ActionListener) e -> {
            WsLinks.removeLink(project, screen.getPath(), tab.id(), file.getPath());
            onUnlink.run();
        });
        unlink.setToolTipText("이 화면과의 연결만 끊습니다. 파일은 지우지 않습니다");
        bar.add(unlink);
        return bar;
    }

    public @NotNull VirtualFile file() {
        return file;
    }

    /** 그 자리로 커서를 옮기고 가운데에 보이게 합니다(호출 흐름에서 누를 때). */
    public void moveTo(int offset) {
        TextEditor e = editor;
        if (e == null) return;
        com.intellij.openapi.editor.Editor ed = e.getEditor();
        int at = Math.max(0, Math.min(offset, ed.getDocument().getTextLength()));
        ed.getCaretModel().moveToOffset(at);
        ed.getSelectionModel().removeSelection();
        // 탭을 막 골랐으면 아직 크기가 0 이라 스크롤이 먹지 않습니다. 그린 뒤에 합니다.
        SwingUtilities.invokeLater(() -> {
            ed.getScrollingModel().scrollToCaret(com.intellij.openapi.editor.ScrollType.CENTER);
            ed.getContentComponent().requestFocusInWindow();
        });
    }

    /** 프로젝트 폴더 기준 경로. 길면 탭 머리글이 지저분해집니다. */
    static String relative(@NotNull Project project, @NotNull VirtualFile file) {
        VirtualFile base = ProjectUtil.guessProjectDir(project);
        String path = file.getPath();
        if (base != null && path.startsWith(base.getPath() + "/")) {
            return path.substring(base.getPath().length() + 1);
        }
        return path;
    }

    @Override
    public void dispose() {
        editor = null;
    }
}
