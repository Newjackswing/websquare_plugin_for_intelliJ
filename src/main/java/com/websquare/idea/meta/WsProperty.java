package com.websquare.idea.meta;

import java.util.List;

/** 컴포넌트 속성 하나. WebSquareConfig.xml 의 &lt;property&gt; 에 대응. */
public final class WsProperty {
    public final String name;
    public final String type;
    public final boolean required;
    public final String defaultValue;
    public final String description;
    /** type="combobox" 등에서 고를 수 있는 값. 없으면 빈 리스트. */
    public final List<String> options;

    public WsProperty(String name, String type, boolean required,
                      String defaultValue, String description, List<String> options) {
        this.name = name;
        this.type = type;
        this.required = required;
        this.defaultValue = defaultValue;
        this.description = description;
        this.options = options == null ? List.of() : List.copyOf(options);
    }
}
