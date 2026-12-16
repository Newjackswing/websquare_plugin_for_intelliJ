package com.websquare.idea.meta;

/** 컴포넌트 이벤트 하나 (onclick, onviewchange 등). */
public final class WsEvent {
    public final String name;
    public final String type;
    public final String description;

    public WsEvent(String name, String type, String description) {
        this.name = name;
        this.type = type;
        this.description = description;
    }
}
