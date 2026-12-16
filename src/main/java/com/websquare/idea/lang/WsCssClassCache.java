package com.websquare.idea.lang;

import com.intellij.openapi.vfs.VirtualFile;
import com.websquare.idea.editor.WsCssResolver;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 화면에 적용된 CSS 의 클래스 이름을 모아 둡니다.
 * 스킨 CSS 는 수십만 줄이 될 수 있어 화면 단위로 캐시합니다.
 */
public final class WsCssClassCache {

    private record Entry(long stamp, Set<String> names) {
    }

    private static final Map<String, Entry> CACHE = new ConcurrentHashMap<>();

    private WsCssClassCache() {
    }

    public static Set<String> classNames(@NotNull VirtualFile screenXml) {
        // 화면이 아니라 CSS 파일들의 수정 시각으로 캐시를 판단합니다.
        // 화면 수정 시각을 쓰면 글자 하나 칠 때마다 CSS 전체를 다시 읽습니다.
        List<VirtualFile> sheets = WsCssResolver.resolve(screenXml);
        long stamp = 0;
        for (VirtualFile css : sheets) {
            stamp = stamp * 31 + css.getModificationStamp();
        }
        Entry e = CACHE.get(screenXml.getPath());
        if (e != null && e.stamp == stamp) return e.names;

        Set<String> all = new LinkedHashSet<>();
        for (VirtualFile css : sheets) {
            all.addAll(WsCssResolver.classNames(css));
            if (all.size() > 20000) break;
        }
        Set<String> result = Collections.unmodifiableSet(all);
        CACHE.put(screenXml.getPath(), new Entry(stamp, result));
        return result;
    }

    public static void clear() {
        CACHE.clear();
    }
}
