package com.websquare.idea.meta;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import org.jetbrains.annotations.NotNull;

public class ReloadMetaAction extends AnAction {
    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        WsMetaService svc = WsMetaService.getInstance();
        svc.invalidate();
        // CSS 탐색·클래스 목록도 함께 다시 읽습니다.
        com.websquare.idea.editor.WsCssResolver.clearCache();
        com.websquare.idea.lang.WsActionGotoHandler.clearCache();
        com.websquare.idea.lang.WsCssClassCache.clear();
        int n = svc.components().size();
        String err = svc.getLastError();
        String msg = err != null
                ? err
                : "컴포넌트 " + n + "개를 읽었습니다.\n" + svc.getLoadedFrom();
        NotificationGroupManager.getInstance()
                .getNotificationGroup("WebSquare")
                .createNotification("WebSquare 컴포넌트 정의", msg,
                        err != null ? NotificationType.WARNING : NotificationType.INFORMATION)
                .notify(e.getProject());
    }
}
