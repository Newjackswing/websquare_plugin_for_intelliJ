package com.websquare.idea.editor;

import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.fileEditor.FileEditorStateLevel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** 선택된 탭과 Source 탭의 캐럿 위치를 함께 보존합니다. */
public class WsEditorState implements FileEditorState {
    public int tabIndex = WsMultiTabEditor.TAB_SOURCE;
    public @Nullable FileEditorState textState;

    @Override
    public boolean canBeMergedWith(@NotNull FileEditorState otherState,
                                   @NotNull FileEditorStateLevel level) {
        return otherState instanceof WsEditorState;
    }
}
