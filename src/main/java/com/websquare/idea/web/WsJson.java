package com.websquare.idea.web;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * 최소 JSON 작성기. 외부 의존성을 두지 않기 위해 직접 만듭니다.
 * 웹뷰로 보내는 메시지를 조립하는 데 씁니다.
 */
public final class WsJson {

    private final StringBuilder sb = new StringBuilder(256);
    private boolean needComma = false;

    public static WsJson obj() {
        WsJson j = new WsJson();
        j.sb.append('{');
        return j;
    }

    public WsJson put(String key, @Nullable String value) {
        comma();
        key(key);
        if (value == null) sb.append("null");
        else quote(value);
        return this;
    }

    public WsJson put(String key, long value) {
        comma();
        key(key);
        sb.append(value);
        return this;
    }

    public WsJson put(String key, boolean value) {
        comma();
        key(key);
        sb.append(value);
        return this;
    }

    /** 이미 JSON 으로 만들어 둔 값을 그대로 넣습니다. */
    public WsJson raw(String key, String json) {
        comma();
        key(key);
        sb.append(json);
        return this;
    }

    /**
     * 읽어 들인 값을 다시 JSON 글로 적습니다.
     *
     * 웹뷰가 보낸 설정을 저장하고 그대로 돌려보내려면 필요합니다. 쓰는 값은
     * {@link com.websquare.idea.js.Json} 이 만드는 Map·List·String·Number·
     * Boolean·null 뿐입니다.
     */
    public static @NotNull String write(@Nullable Object value) {
        StringBuilder sb = new StringBuilder();
        writeTo(sb, value);
        return sb.toString();
    }

    private static void writeTo(@NotNull StringBuilder sb, @Nullable Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String text) {
            sb.append(str(text));
        } else if (value instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (value instanceof Number n) {
            // 정수는 소수점 없이 적습니다. 1.0 은 받는 쪽에서 어색합니다.
            double d = n.doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d)) sb.append((long) d);
            else sb.append(n);
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() == null) continue;
                if (!first) sb.append(',');
                first = false;
                sb.append(str(String.valueOf(e.getKey()))).append(':');
                writeTo(sb, e.getValue());
            }
            sb.append('}');
        } else if (value instanceof Iterable<?> list) {
            sb.append('[');
            boolean first = true;
            for (Object o : list) {
                if (!first) sb.append(',');
                first = false;
                writeTo(sb, o);
            }
            sb.append(']');
        } else {
            sb.append(str(String.valueOf(value)));
        }
    }

    public String done() {
        sb.append('}');
        return sb.toString();
    }

    private void comma() {
        if (needComma) sb.append(',');
        needComma = true;
    }

    private void key(String k) {
        quote(k);
        sb.append(':');
    }

    private void quote(String s) {
        sb.append('"');
        escapeInto(s, sb);
        sb.append('"');
    }

    public static String str(@Nullable String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder(s.length() + 8).append('"');
        escapeInto(s, b);
        return b.append('"').toString();
    }

    private static void escapeInto(String s, StringBuilder out) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    // U+2028/2029 는 JS 소스에 그대로 들어가면 줄바꿈으로 해석됩니다.
                    if (c < 0x20 || c == ' ' || c == ' ') {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
    }
}
