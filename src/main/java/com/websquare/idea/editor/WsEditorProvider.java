package com.websquare.idea.editor;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import com.websquare.idea.lang.WsXmlUtil;
import org.jetbrains.annotations.NotNull;

/** WebSquare 화면 XML 을 멀티탭 에디터로 엽니다. */
/**
 * HIDE_DEFAULT_EDITOR 정책은 DumbAware provider 에서만 허용됩니다.
 * DumbAware 가 아니면 정책이 무시되고 기본 XML 에디터가 함께 열립니다.
 */
public class WsEditorProvider implements FileEditorProvider, DumbAware {

    @Override
    public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {
        if (file instanceof LightVirtualFile) return false;
        return WsXmlUtil.isWebSquareXmlByHead(file);
    }

    @Override
    public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
        return new WsMultiTabEditor(project, file);
    }

    @Override
    public @NotNull String getEditorTypeId() {
        return "websquare-screen-editor";
    }

    @Override
    public @NotNull FileEditorPolicy getPolicy() {
        // 기본 XML 에디터 대신 이 에디터를 씁니다. Source 탭 안에 텍스트 에디터가 들어갑니다.
        return FileEditorPolicy.HIDE_DEFAULT_EDITOR;
    }
}
