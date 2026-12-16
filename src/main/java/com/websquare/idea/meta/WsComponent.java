package com.websquare.idea.meta;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** WebSquare 컴포넌트 정의 하나. */
public final class WsComponent {
    public final String id;
    public final String display;
    public final String category;
    public final String namespaceUri;
    /** WebSquareConfig.xml 의 realType. 초기 XML 모양과 팔레트 분류에 씁니다. */
    public final String realType;
    public final String summary;
    public final String description;
    public final boolean container;
    public final boolean visible;
    public final boolean deprecated;
    public final List<WsProperty> properties;
    public final List<WsEvent> events;
    /** 이 컴포넌트가 들어갈 수 있는 부모 컴포넌트 id. 비어 있으면 제약 없음. */
    public final List<String> parents;

    private final Map<String, WsProperty> propByName;

    public WsComponent(String id, String display, String category, String namespaceUri,
                       String realType, String summary, String description, boolean container,
                       boolean visible, boolean deprecated,
                       List<WsProperty> properties, List<WsEvent> events,
                       List<String> parents) {
        this.id = id;
        this.display = display == null || display.isBlank() ? id : display;
        this.category = category;
        this.namespaceUri = namespaceUri;
        this.realType = realType == null || realType.isBlank() ? id : realType;
        this.summary = summary;
        this.description = description;
        this.container = container;
        this.visible = visible;
        this.deprecated = deprecated;
        this.properties = List.copyOf(properties);
        this.events = List.copyOf(events);
        this.parents = List.copyOf(parents);
        this.propByName = this.properties.stream()
                .collect(java.util.stream.Collectors.toMap(p -> p.name, p -> p, (a, b) -> a));
    }

    /** w2 / xf 등 접두사를 뺀 태그 이름. */
    public String tagName() {
        return id;
    }

    /** 이 컴포넌트가 쓰는 네임스페이스 접두사 추정값. */
    public String preferredPrefix() {
        if (namespaceUri == null) return "w2";
        if (namespaceUri.contains("w3.org/2002/xforms")) return "xf";
        if (namespaceUri.contains("w3.org/1999/xhtml")) return "";
        return "w2";
    }

    private static final java.util.regex.Pattern DATA_TYPE =
            java.util.regex.Pattern.compile("^(alias)?(linked)?data(map|list)$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * 팔레트에 올릴 컴포넌트인지. 숨김·분류없음·표시이름없음은 제외하고,
     * 부모가 지정된 자식 전용 컴포넌트(label, choices 등), body,
     * 데이터 전용 요소(dataList/dataMap/alias*)도 제외합니다.
     */
    public boolean paletteVisible() {
        return visible
                && category != null && !category.isBlank()
                && display != null && !display.isBlank()
                && parents.isEmpty()
                && !"body".equals(realType)
                && !DATA_TYPE.matcher(realType).matches();
    }

    public @Nullable WsProperty property(String name) {
        return propByName.get(name);
    }
}
