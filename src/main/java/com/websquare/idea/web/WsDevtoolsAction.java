package com.websquare.idea.web;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.websquare.idea.editor.WsMultiTabEditor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 웹뷰 개발자 도구를 엽니다.
 *
 * 폐쇄망에서는 웹뷰 안에서 난 오류를 볼 길이 없습니다. 콘솔을 직접 보는 것이
 * 가장 빠릅니다.
 */
public final class WsDevtoolsAction extends AnAction {

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        e.getPresentation().setEnabled(designerOf(e) != null);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        WsDesignerPanel designer = designerOf(e);
        if (designer != null) designer.openDevtools();
    }

    private static @Nullable WsDesignerPanel designerOf(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) return null;
        FileEditor selected = FileEditorManager.getInstance(project).getSelectedEditor();
        return selected instanceof WsMultiTabEditor tabs ? tabs.getDesigner() : null;
    }
}
