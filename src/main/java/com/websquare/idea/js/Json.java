package com.websquare.idea.js;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 최소 JSON 파서. tern 정의 파일만 읽으면 되므로 외부 의존성을 두지 않습니다.
 * 값은 Map&lt;String,Object&gt; / List&lt;Object&gt; / String / Double / Boolean / null 로 표현됩니다.
 */
public final class Json {

    private final String s;
    private int i;

    private Json(String s) {
        this.s = s;
    }

    public static Object parse(String text) {
        Json p = new Json(text);
        p.ws();
        Object v = p.value();
        p.ws();
        return v;
    }

    @SuppressWarnings("unchecked")
    public static @Nullable Map<String, Object> asMap(@Nullable Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    public static @Nullable String asString(@Nullable Object o) {
        return o instanceof String ? (String) o : null;
    }

    @SuppressWarnings("unchecked")
    public static @Nullable List<Object> asList(@Nullable Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    /** 숫자는 Double 로 파싱됩니다. 글자 위치·버전은 정수로 받습니다. */
    public static int asInt(@Nullable Object o, int fallback) {
        return o instanceof Number n ? (int) n.doubleValue() : fallback;
    }

    public static double asDouble(@Nullable Object o, double fallback) {
        return o instanceof Number n ? n.doubleValue() : fallback;
    }

    public static long asLong(@Nullable Object o, long fallback) {
        return o instanceof Number n ? (long) n.doubleValue() : fallback;
    }

    private void ws() {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
    }

    private RuntimeException err(String msg) {
        return new IllegalArgumentException("JSON " + msg + " @" + i);
    }

    private Object value() {
        if (i >= s.length()) throw err("예상치 못한 끝");
        char c = s.charAt(i);
        switch (c) {
            case '{': return object();
            case '[': return array();
            case '"': return string();
            case 't':
                expect("true");
                return Boolean.TRUE;
            case 'f':
                expect("false");
                return Boolean.FALSE;
            case 'n':
                expect("null");
                return null;
            default: return number();
        }
    }

    private void expect(String lit) {
        if (!s.startsWith(lit, i)) throw err("'" + lit + "' 기대");
        i += lit.length();
    }

    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>();
        i++; // {
        ws();
        if (i < s.length() && s.charAt(i) == '}') { i++; return m; }
        while (true) {
            ws();
            String k = string();
            ws();
            if (i >= s.length() || s.charAt(i) != ':') throw err("':' 기대");
            i++;
            ws();
            m.put(k, value());
            ws();
            if (i >= s.length()) throw err("'}' 기대");
            char c = s.charAt(i++);
            if (c == '}') return m;
            if (c != ',') throw err("',' 또는 '}' 기대");
        }
    }

    private List<Object> array() {
        List<Object> l = new ArrayList<>();
        i++; // [
        ws();
        if (i < s.length() && s.charAt(i) == ']') { i++; return l; }
        while (true) {
            ws();
            l.add(value());
            ws();
            if (i >= s.length()) throw err("']' 기대");
            char c = s.charAt(i++);
            if (c == ']') return l;
            if (c != ',') throw err("',' 또는 ']' 기대");
        }
    }

    private String string() {
        if (i >= s.length() || s.charAt(i) != '"') throw err("'\"' 기대");
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c != '\\') { sb.append(c); continue; }
            if (i >= s.length()) break;
            char e = s.charAt(i++);
            switch (e) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (i + 4 > s.length()) throw err("\\u 형식 오류");
                    sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                    i += 4;
                    break;
                default: throw err("알 수 없는 이스케이프 \\" + e);
            }
        }
        throw err("문자열이 닫히지 않음");
    }

    private Double number() {
        int st = i;
        if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
        while (i < s.length() && "0123456789.eE+-".indexOf(s.charAt(i)) >= 0) i++;
        if (st == i) throw err("숫자 기대");
        return Double.parseDouble(s.substring(st, i));
    }
}
