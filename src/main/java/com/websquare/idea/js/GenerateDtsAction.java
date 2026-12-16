package com.websquare.idea.js;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 설정된 WebSquare 폴더의 tern 정의에서 websquare.d.ts 를 만들어
 * 프로젝트의 .websquare/ 아래에 둡니다. IDE 의 JavaScript 지원이
 * 이 파일을 인덱싱해 자동완성에 씁니다.
 */
public class GenerateDtsAction extends AnAction {

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) return;
        String base = project.getBasePath();
        if (base == null) {
            notifyUser(project, "프로젝트 경로를 찾을 수 없습니다.", NotificationType.ERROR);
            return;
        }

        new Task.Backgroundable(project, "WebSquare JS 타입 정의 생성", false) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                WsJsApiService api = WsJsApiService.getInstance();
                api.invalidate();
                Map<String, Object> tern = api.root();
                if (tern.isEmpty()) {
                    String err = api.getLastError();
                    notifyUser(project, err != null ? err : "WebSquare.json 을 읽지 못했습니다.",
                            NotificationType.ERROR);
                    return;
                }
                try {
                    indicator.setText("타입 정의 생성 중…");
                    DtsGenerator gen = new DtsGenerator();
                    String dts = gen.generate(tern);

                    Path dir = Path.of(base, ".websquare");
                    Files.createDirectories(dir);
                    Path out = dir.resolve("websquare.d.ts");
                    Files.writeString(out, dts, StandardCharsets.UTF_8);

                    ApplicationManager.getApplication().invokeLater(() ->
                            ApplicationManager.getApplication().runWriteAction(() -> {
                                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(out);
                            }));

                    notifyUser(project, String.format(
                                    "%s\n컴포넌트 %d개, 메서드 %d개 (리턴타입 %d개 확보)",
                                    out, gen.interfaces, gen.methods, gen.returnsKnown),
                            NotificationType.INFORMATION);
                } catch (Exception ex) {
                    notifyUser(project, "생성 실패: " + ex.getMessage(), NotificationType.ERROR);
                }
            }
        }.queue();
    }

    private static void notifyUser(Project p, String msg, NotificationType t) {
        NotificationGroupManager.getInstance()
                .getNotificationGroup("WebSquare")
                .createNotification("WebSquare JS 타입 정의", msg, t)
                .notify(p);
    }
}
