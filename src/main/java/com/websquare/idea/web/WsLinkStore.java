package com.websquare.idea.web;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 화면별 연결을 <b>프로젝트마다</b> 기억합니다({@code .idea/workspace.xml}).
 *
 * 경로는 프로젝트 폴더 기준 상대경로로 담습니다({@link WsLinks} 가 바꿉니다).
 * 그래서 프로젝트 폴더를 옮기거나 다른 PC 에서 같은 저장소를 열어도
 * (workspace.xml 을 함께 옮기면) 연결이 그대로입니다.
 *
 * 예전에는 IDE 전역 설정(websquare-view.xml)에 절대경로로 담았습니다.
 * 그 값은 처음 열 때 이리로 옮기고, 원래 것은 지우지 않습니다 — 예전 판으로
 * 되돌려도 연결이 남아 있게.
 */
@Service(Service.Level.PROJECT)
@State(name = "WebSquareLinks", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class WsLinkStore implements PersistentStateComponent<WsViewStore.Values> {

    private WsViewStore.Values state = new WsViewStore.Values();

    public static WsLinkStore getInstance(@NotNull Project project) {
        return project.getService(WsLinkStore.class);
    }

    @Override
    public synchronized @NotNull WsViewStore.Values getState() {
        return state;
    }

    @Override
    public synchronized void loadState(@NotNull WsViewStore.Values s) {
        state = s;
        if (state.values == null) state.values = new LinkedHashMap<>();
    }

    public synchronized @NotNull Map<String, String> all() {
        return new LinkedHashMap<>(state.values);
    }

    public synchronized @Nullable String get(@NotNull String key) {
        return state.values.get(key);
    }

    /** 값이 null 이면 지웁니다. */
    public synchronized void put(@NotNull String key, @Nullable String value) {
        if (value == null) {
            state.values.remove(key);
        } else {
            state.values.put(key, value);
        }
    }
}
