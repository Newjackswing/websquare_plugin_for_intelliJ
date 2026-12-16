package com.websquare.idea;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.util.xmlb.XmlSerializerUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 플러그인 설정. Inswave 파일을 번들하지 않으므로, 사용자가 설치한
 * WebSquare Studio 경로를 지정받아 런타임에 읽습니다.
 */
@State(name = "WebSquareSettings", storages = @Storage("websquare.xml"))
public final class WsSettings implements PersistentStateComponent<WsSettings> {

    /** WebSquare Studio 설치 폴더(또는 리소스 번들이 있는 폴더). */
    public String studioPath = "";

    /** Design 탭에 적용할 CSS/스킨 폴더. 비우면 프로젝트에서 자동으로 찾습니다. */
    public String cssPath = "";

    /** Design 탭 미리보기에 쓸 로컬 서버 URL. 넣으면 자체 렌더링 대신 이 주소를 띄웁니다. */
    public String previewBaseUrl = "";

    /** Design 탭 자동 새로고침. */
    public boolean autoRefreshDesign = true;

    public static WsSettings getInstance() {
        return ApplicationManager.getApplication().getService(WsSettings.class);
    }

    @Override
    public @Nullable WsSettings getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull WsSettings state) {
        XmlSerializerUtil.copyBean(state, this);
    }

    /** 컴포넌트 정의. 폴더 안이든 jar 안이든 찾습니다. */
    public @Nullable WsResource findComponentConfig() {
        return find("WebSquareConfig.xml",
                "config/WebSquareConfig.xml");
    }

    /** tern 형식 JS API 정의. */
    public @Nullable WsResource findTernJson() {
        return find("WebSquare.json",
                "APIs/tern-json/WebSquare.json",
                "ternjs/node_modules/tern-WebSquare/WebSquare.json");
    }

    /**
     * studioPath 아래에서 fileName 을 찾습니다.
     * 1) 흔한 상대 경로를 먼저 확인
     * 2) 폴더 트리를 제한 깊이로 탐색
     * 3) 못 찾으면 이름이 그럴듯한 jar 내부까지 확인
     */
    private @Nullable WsResource find(@NotNull String fileName, String... hints) {
        if (studioPath == null || studioPath.isBlank()) return null;
        Path root = Path.of(studioPath);
        if (!Files.isDirectory(root)) {
            // 사용자가 jar 를 직접 지정한 경우도 받아 줍니다.
            if (Files.isRegularFile(root) && root.toString().toLowerCase().endsWith(".jar")) {
                WsResource r = findInJar(root, fileName);
                if (r != null) return r;
            }
            return null;
        }

        for (String h : hints) {
            Path p = root.resolve(h);
            if (Files.isRegularFile(p)) return WsResource.ofFile(p);
        }
        Path direct = root.resolve(fileName);
        if (Files.isRegularFile(direct)) return WsResource.ofFile(direct);

        // 폴더 트리 탐색
        try (Stream<Path> walk = Files.walk(root, 8)) {
            Path hit = walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equals(fileName))
                    .findFirst().orElse(null);
            if (hit != null) return WsResource.ofFile(hit);
        } catch (Exception ignored) {
            // 접근 불가 폴더는 건너뜁니다.
        }

        // jar 내부 탐색. p2 가 번들을 풀지 않은 설치본을 위한 경로입니다.
        for (Path jar : candidateJars(root)) {
            WsResource r = findInJar(jar, fileName);
            if (r != null) return r;
        }
        return null;
    }

    /** WebSquare 리소스가 들어 있을 만한 jar 들. 전체를 뒤지면 느려서 이름으로 좁힙니다. */
    private static List<Path> candidateJars(@NotNull Path root) {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root, 6)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        return n.endsWith(".jar")
                                && (n.contains("websquare") || n.contains("inswave"));
                    })
                    .forEach(out::add);
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
        // resource 번들을 먼저 봅니다.
        out.sort((a, b) -> {
            boolean ra = a.getFileName().toString().contains("resource");
            boolean rb = b.getFileName().toString().contains("resource");
            return ra == rb ? 0 : ra ? -1 : 1;
        });
        return out;
    }

    private static @Nullable WsResource findInJar(@NotNull Path jar, @NotNull String fileName) {
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String name = e.getName();
                int slash = name.lastIndexOf('/');
                String base = slash < 0 ? name : name.substring(slash + 1);
                if (base.equals(fileName)) {
                    return WsResource.ofJarEntry(jar, name);
                }
            }
        } catch (Exception ignored) {
            // 열 수 없는 jar 는 건너뜁니다.
        }
        return null;
    }
}
