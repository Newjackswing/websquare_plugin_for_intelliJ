package com.websquare.idea.web;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.vfs.VirtualFile;
import com.websquare.idea.WsResource;
import com.websquare.idea.WsSettings;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 호스트 JS 에 넘길 경로를 찾습니다.
 *
 * 웹 루트: 화면 XML 에서 위로 올라가며 {@code websquare/config.xml} 이 있는 폴더.
 * 컴포넌트 정의: 설정에서 찾은 WebSquareConfig.xml. jar 안이면 임시 폴더로 꺼냅니다.
 */
public final class WsProject {

    private static final Logger LOG = Logger.getInstance(WsProject.class);

    private static @Nullable Path extractedDefs;
    private static @Nullable String extractedFrom;

    private WsProject() {
    }

    /** 화면 XML 이 속한 웹 애플리케이션 루트. */
    public static @Nullable Path webRoot(@Nullable VirtualFile screen) {
        if (screen == null) return null;
        for (VirtualFile dir = screen.getParent(); dir != null; dir = dir.getParent()) {
            VirtualFile ws = dir.findChild("websquare");
            if (ws != null && ws.isDirectory() && ws.findChild("config.xml") != null) {
                return safePath(dir);
            }
        }
        // config.xml 이 없으면 websquare 폴더만 있는 경우라도 그 상위를 씁니다.
        for (VirtualFile dir = screen.getParent(); dir != null; dir = dir.getParent()) {
            VirtualFile ws = dir.findChild("websquare");
            if (ws != null && ws.isDirectory()) return safePath(dir);
        }
        return null;
    }

    private static @Nullable Path safePath(VirtualFile dir) {
        try {
            return Path.of(dir.getPath());
        } catch (Exception e) {
            return null;
        }
    }

    /** WebSquareConfig.xml 의 실제 파일 경로. jar 안이면 꺼내 둔 사본. */
    public static @Nullable Path definitionFile() {
        WsResource res = WsSettings.getInstance().findComponentConfig();
        if (res == null) return null;
        if (!res.inJar()) {
            try {
                return Path.of(res.label()).toAbsolutePath().normalize();
            } catch (Exception e) {
                return null;
            }
        }
        if (extractedDefs != null && res.label().equals(extractedFrom) && Files.isRegularFile(extractedDefs)) {
            return extractedDefs;
        }
        try {
            Path dir = Files.createTempDirectory("websquare-defs");
            Path out = dir.resolve("WebSquareConfig.xml");
            try (InputStream in = res.open()) {
                Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            }
            out.toFile().deleteOnExit();
            dir.toFile().deleteOnExit();
            extractedDefs = out;
            extractedFrom = res.label();
            return out;
        } catch (IOException e) {
            LOG.warn("컴포넌트 정의를 임시 폴더로 꺼내지 못했습니다: " + res.label(), e);
            return null;
        }
    }

    /** WebSquare Studio(이클립스) 설치 폴더. 웹 루트에 스킨이 없을 때 엔진에서 찾습니다. */
    public static @Nullable Path installRoot() {
        String s = WsSettings.getInstance().studioPath;
        if (s == null || s.isBlank()) return null;
        try {
            Path p = Path.of(s).toAbsolutePath().normalize();
            return Files.isDirectory(p) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 설정에 적어 둔 CSS/스킨 폴더. 웹 루트 기준 상대 경로로 바꿔 넘깁니다. */
    public static @Nullable String skinPath(@Nullable Path webRoot) {
        String s = WsSettings.getInstance().cssPath;
        if (s == null || s.isBlank()) return null;
        try {
            Path p = Path.of(s).toAbsolutePath().normalize();
            if (webRoot != null && p.startsWith(webRoot)) {
                return webRoot.relativize(p).toString().replace('\\', '/');
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** CSS 폴더가 웹 루트 밖이면 그 폴더 자체를 읽을 수 있게 열어 줘야 합니다. */
    public static @Nullable Path cssRoot() {
        String s = WsSettings.getInstance().cssPath;
        if (s == null || s.isBlank()) return null;
        try {
            Path p = Path.of(s).toAbsolutePath().normalize();
            return Files.isDirectory(p) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static @NotNull String sep() {
        return java.io.File.separator;
    }
}
