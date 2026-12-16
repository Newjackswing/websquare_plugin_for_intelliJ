package com.websquare.idea;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 설정된 WebSquare 폴더에서 찾은 파일 하나.
 *
 * p2 가 번들을 폴더로 풀어 놓으면 일반 파일이지만, jar 로 남아 있는 설치본도
 * 있습니다. 두 경우를 같은 방식으로 읽기 위해 감싸 둡니다.
 */
public final class WsResource {

    private final @Nullable Path file;
    private final @Nullable Path jar;
    private final @Nullable String entry;

    private WsResource(@Nullable Path file, @Nullable Path jar, @Nullable String entry) {
        this.file = file;
        this.jar = jar;
        this.entry = entry;
    }

    public static WsResource ofFile(@NotNull Path file) {
        return new WsResource(file, null, null);
    }

    public static WsResource ofJarEntry(@NotNull Path jar, @NotNull String entry) {
        return new WsResource(null, jar, entry);
    }

    public boolean inJar() {
        return jar != null;
    }

    /** 설정 화면에 보여줄 경로. */
    public String label() {
        if (file != null) return file.toString();
        return jar + " ! " + entry;
    }

    public InputStream open() throws IOException {
        if (file != null) {
            return new BufferedInputStream(Files.newInputStream(file));
        }
        if (jar == null || entry == null) throw new IOException("빈 리소스");
        ZipFile zf = new ZipFile(jar.toFile());
        ZipEntry e = zf.getEntry(entry);
        if (e == null) {
            zf.close();
            throw new IOException("jar 안에 항목이 없습니다: " + entry);
        }
        InputStream raw = zf.getInputStream(e);
        // 스트림을 닫을 때 ZipFile 도 함께 닫습니다.
        return new BufferedInputStream(raw) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    zf.close();
                }
            }
        };
    }
}
