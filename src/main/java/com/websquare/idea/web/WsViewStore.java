package com.websquare.idea.web;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.util.xmlb.annotations.MapAnnotation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 디자이너 보기 설정을 기억합니다.
 *
 * 팔레트 즐겨찾기, 탭 순서·위치, 패널 글꼴, 미니맵처럼 "눌러서 바꾸는 것"들입니다.
 * 값은 웹뷰가 쓰는 모양 그대로 JSON 문자열로 담아 둡니다. 플러그인이 뜻을
 * 해석하지 않으므로, 설정 항목이 늘어도 이 클래스는 그대로 둡니다.
 */
@State(name = "WebSquareViewState", storages = @Storage("websquare-view.xml"))
public final class WsViewStore implements PersistentStateComponent<WsViewStore.Values> {

    public static final class Values {
        @MapAnnotation(surroundWithTag = false, keyAttributeName = "key", valueAttributeName = "value",
                entryTagName = "entry")
        public Map<String, String> values = new LinkedHashMap<>();
    }

    private Values state = new Values();

    public static WsViewStore getInstance() {
        return ApplicationManager.getApplication().getService(WsViewStore.class);
    }

    @Override
    public @NotNull Values getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull Values s) {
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
    public synchronized void put(@NotNull String key, @Nullable String json) {
        if (json == null) {
            state.values.remove(key);
        } else {
            state.values.put(key, json);
        }
    }
}
