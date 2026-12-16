package com.websquare.idea.web;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

/** 파일을 IDE 에서 열고, 필요하면 그 자리를 골라 보여 줍니다. */
public final class WsOpen {

    private static final Logger LOG = Logger.getInstance(WsOpen.class);

    private WsOpen() {
    }

    public static @Nullable VirtualFile find(@Nullable String absolutePath) {
        if (absolutePath == null || absolutePath.isBlank()) return null;
        try {
            LocalFileSystem fs = LocalFileSystem.getInstance();
            // VirtualFile.getPath() 는 윈도우에서도 '/' 를 씁니다. 그 꼴로 먼저
            // 찾습니다 — NIO 로 바꾸면서 어긋나는 경우가 있습니다.
            VirtualFile byPath = fs.findFileByPath(absolutePath.replace('\\', '/'));
            if (byPath != null) return byPath;

            Path path = Path.of(absolutePath);
            VirtualFile known = fs.findFileByNioFile(path);
            if (known != null) return known;
            // 새로고침은 디스크를 건드립니다. EDT 에서는 하지 않습니다 —
            // 화면이 멈추거나 경고가 납니다.
            if (ApplicationManager.getApplication().isDispatchThread()) return null;
            return fs.refreshAndFindFileByNioFile(path);
        } catch (Exception e) {
            return null;
        }
    }

    /** 줄·칸이 있으면 그 자리로, 범위가 있으면 선택까지 합니다. */
    public static boolean open(@NotNull Project project, @Nullable String absolutePath,
                               int line, int ch, int endLine, int endCh) {
        VirtualFile vf = find(absolutePath);
        if (vf == null) return false;
        if (line < 0) {
            FileEditorManager.getInstance(project).openFile(vf, true);
            return true;
        }
        OpenFileDescriptor d = new OpenFileDescriptor(project, vf, line, Math.max(ch, 0));
        var editor = FileEditorManager.getInstance(project).openTextEditor(d, true);
        if (editor != null && endLine >= 0) {
            Document doc = editor.getDocument();
            int from = offset(doc, line, ch);
            int to = offset(doc, endLine, endCh);
            if (to > from) editor.getSelectionModel().setSelection(from, to);
        }
        return true;
    }

    private static int offset(Document doc, int line, int ch) {
        int l = Math.max(0, Math.min(line, doc.getLineCount() - 1));
        int start = doc.getLineStartOffset(l);
        int end = doc.getLineEndOffset(l);
        return Math.min(start + Math.max(ch, 0), end);
    }

    /** IDE 의 뒤로/앞으로 이동. 웹뷰 위에서 누른 마우스 버튼이 IDE 로 가지 않아 넘겨받습니다. */
    public static void navigate(@NotNull Project project, boolean back, @NotNull DataContext context) {
        AnAction action = ActionManager.getInstance()
                .getAction(back ? IdeActions.ACTION_GOTO_BACK : IdeActions.ACTION_GOTO_FORWARD);
        if (action == null) return;
        try {
            ActionUtil.invokeAction(action, context, "WebSquare", null, null);
        } catch (Exception e) {
            LOG.warn("이동 기록 액션 실행 실패", e);
        }
    }

    /**
     * Submission 의 요청 URL 을 처리하는 컨트롤러 메서드를 엽니다.
     *
     * 찾는 일은 {@link WsAutoLink#findActionTarget} 에 맡깁니다. 자동 연결과
     * 같은 탐색을 써야 한쪽만 되는 일이 없습니다.
     */
    public static boolean openAction(@NotNull Project project, @Nullable String action) {
        if (action == null || action.isBlank()) return false;
        WsAutoLink.Hit hit = WsAutoLink.findActionTarget(project, action);
        if (hit == null) return false;

        Document doc = ReadAction.compute(() ->
                FileDocumentManager.getInstance().getDocument(hit.file()));
        if (doc == null) return open(project, hit.file().getPath(), -1, 0, -1, -1);
        int line = ReadAction.compute(() ->
                doc.getLineNumber(Math.min(Math.max(hit.offset(), 0), doc.getTextLength())));
        return open(project, hit.file().getPath(), line, 0, -1, -1);
    }
}
