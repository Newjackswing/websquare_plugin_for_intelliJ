package com.websquare.idea.web;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 자바 소스를 <b>글자로</b> 읽는 도구들. IntelliJ 에 기대지 않아 단위 테스트로 확인합니다.
 *
 * Java 플러그인(PSI)이 없어도 돌아야 해서 파서를 쓰지 않습니다. 대신 주석과
 * 문자열 안을 공백으로 가린 "가린 글" 위에서 구조(괄호·중괄호)를 셉니다.
 * 가린 글은 원래 글과 길이가 같아 오프셋을 그대로 씁니다.
 */
public final class WsJavaText {

    private WsJavaText() {
    }

    /** 메서드 하나. 오프셋은 원래 글 기준이고, body 는 { 와 } 를 포함하는 범위입니다. */
    public record Method(String name, int nameOffset, int bodyStart, int bodyEnd) {
    }

    /** {@code var.method(} 호출. type 은 var 의 선언 타입입니다. */
    public record Call(String type, String method, int offset) {
    }

    /** 쿼리를 부르는 호출. sqlId 는 첫 인자를 계산한 문자열입니다. strict 는 이름이 잘 알려진 SqlSession 메서드인지. */
    public record SqlCall(String method, String sqlId, int offset, boolean strict) {
    }

    // ---------- 가리기 ----------

    /** 주석은 공백으로, 문자열·글자 리터럴의 <b>안쪽</b>은 공백으로 바꿉니다. 따옴표와 줄바꿈은 둡니다. */
    public static @NotNull String mask(@NotNull String text) {
        return blank(text, true);
    }

    /** 주석만 공백으로 바꿉니다. 문자열은 그대로 둡니다(상수를 읽을 때). */
    public static @NotNull String stripComments(@NotNull String text) {
        return blank(text, false);
    }

    private static String blank(String s, boolean strings) {
        char[] out = s.toCharArray();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            char d = i + 1 < n ? s.charAt(i + 1) : '\0';
            if (c == '/' && d == '/') {
                while (i < n && s.charAt(i) != '\n') out[i++] = ' ';
            } else if (c == '/' && d == '*') {
                out[i] = ' ';
                out[i + 1] = ' ';
                i += 2;
                while (i < n && !(s.charAt(i) == '*' && i + 1 < n && s.charAt(i + 1) == '/')) {
                    if (s.charAt(i) != '\n') out[i] = ' ';
                    i++;
                }
                if (i < n) {
                    out[i] = ' ';
                    if (i + 1 < n) out[i + 1] = ' ';
                    i += 2;
                }
            } else if (c == '"' && d == '"' && i + 2 < n && s.charAt(i + 2) == '"') {
                // 텍스트 블록 """ ... """
                i += 3;
                while (i < n && !(s.startsWith("\"\"\"", i) && s.charAt(i - 1) != '\\')) {
                    if (strings && s.charAt(i) != '\n') out[i] = ' ';
                    i++;
                }
                i = Math.min(n, i + 3);
            } else if (c == '"' || c == '\'') {
                i++;
                while (i < n && s.charAt(i) != c && s.charAt(i) != '\n') {
                    if (s.charAt(i) == '\\' && i + 1 < n) {
                        if (strings) {
                            out[i] = ' ';
                            out[i + 1] = ' ';
                        }
                        i += 2;
                        continue;
                    }
                    if (strings) out[i] = ' ';
                    i++;
                }
                i++;
            } else {
                i++;
            }
        }
        return new String(out);
    }

    // ---------- 구조 ----------

    private static final Pattern NAME_PAREN = Pattern.compile("(?<![\\w@.$])([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Set<String> NOT_METHOD = Set.of(
            "if", "for", "while", "switch", "catch", "synchronized", "return", "new", "else",
            "try", "do", "throw", "super", "this", "assert", "case", "finally");

    /** 본문이 있는 메서드 선언들(생성자 포함). 순서는 글에 나온 순서입니다. */
    public static @NotNull List<Method> methods(@NotNull String text) {
        String m = mask(text);
        List<Method> out = new ArrayList<>();
        Matcher mt = NAME_PAREN.matcher(m);
        int from = 0;
        while (from < m.length() && mt.find(from)) {
            String name = mt.group(1);
            from = mt.end();
            if (NOT_METHOD.contains(name)) continue;
            if (precededByNew(m, mt.start(1))) continue;
            int close = matching(m, mt.end() - 1, '(', ')');
            if (close < 0) continue;
            int k = skipSpace(m, close + 1);
            if (m.startsWith("throws", k) && (k + 6 >= m.length() || !Character.isJavaIdentifierPart(m.charAt(k + 6)))) {
                while (k < m.length() && m.charAt(k) != '{' && m.charAt(k) != ';') k++;
            }
            if (k >= m.length() || m.charAt(k) != '{') continue;
            int end = matching(m, k, '{', '}');
            if (end < 0) continue;
            out.add(new Method(name, mt.start(1), k, end + 1));
            // 본문 안의 지역 클래스·람다는 건너뜁니다. 메서드 안에 메서드는 없습니다.
            from = end + 1;
        }
        return out;
    }

    private static boolean precededByNew(String m, int at) {
        int k = at - 1;
        while (k >= 0 && Character.isWhitespace(m.charAt(k))) k--;
        return k >= 2 && m.startsWith("new", k - 2) && (k - 3 < 0 || !Character.isJavaIdentifierPart(m.charAt(k - 3)));
    }

    private static int skipSpace(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    /** 여는 괄호 자리에서 짝이 맞는 닫는 괄호 자리. 가린 글에서만 씁니다. */
    static int matching(String m, int open, char o, char c) {
        int depth = 0;
        for (int i = open; i < m.length(); i++) {
            char ch = m.charAt(i);
            if (ch == o) depth++;
            else if (ch == c && --depth == 0) return i;
        }
        return -1;
    }

    /**
     * 그 자리(애너테이션 끝) 뒤에 처음 나오는 메서드. 사이에 class·interface 가
     * 있으면 클래스에 붙은 애너테이션이므로 null 입니다.
     */
    public static @Nullable Method methodAfter(@NotNull String text, int pos) {
        return methodAfter(mask(text), methods(text), pos);
    }

    /** 가린 글과 메서드 목록을 미리 구해 둔 경우(한 파일에서 여러 번 찾을 때). */
    public static @Nullable Method methodAfter(@NotNull String m, @NotNull List<Method> methods, int pos) {
        for (Method method : methods) {
            if (method.nameOffset() < pos) continue;
            String between = m.substring(Math.min(pos, method.nameOffset()), method.nameOffset());
            if (Pattern.compile("\\b(class|interface|enum|record)\\b").matcher(between).find()) return null;
            return method;
        }
        return null;
    }

    /** 이름이 같은 첫 메서드. */
    public static @Nullable Method findMethod(@NotNull String text, @NotNull String name) {
        for (Method method : methods(text)) {
            if (method.name().equals(name)) return method;
        }
        return null;
    }

    /** 본문 없는 선언(인터페이스 메서드)의 이름 자리. 없으면 -1. */
    public static int declarationOffset(@NotNull String text, @NotNull String name) {
        String m = mask(text);
        Matcher mt = Pattern.compile("(?<![\\w@.$])" + Pattern.quote(name) + "\\s*\\(").matcher(m);
        while (mt.find()) {
            if (precededByNew(m, mt.start())) continue;
            int close = matching(m, mt.end() - 1, '(', ')');
            if (close < 0) continue;
            int k = skipSpace(m, close + 1);
            if (m.startsWith("throws", k)) {
                while (k < m.length() && m.charAt(k) != '{' && m.charAt(k) != ';') k++;
            }
            // 호출이 아니라 선언이려면 앞에 타입이 있어야 합니다(앞 글자가 글자·> ·]).
            int b = mt.start() - 1;
            while (b >= 0 && Character.isWhitespace(m.charAt(b))) b--;
            boolean typed = b >= 0 && (Character.isJavaIdentifierPart(m.charAt(b)) || m.charAt(b) == '>' || m.charAt(b) == ']');
            if (typed && Character.isJavaIdentifierPart(m.charAt(b))) {
                int w = b;
                while (w >= 0 && Character.isJavaIdentifierPart(m.charAt(w))) w--;
                if (NOT_METHOD.contains(m.substring(w + 1, b + 1))) typed = false;
            }
            if (typed && k < m.length() && (m.charAt(k) == ';' || m.charAt(k) == '{')) return mt.start();
        }
        return -1;
    }

    private static final Pattern DECL = Pattern.compile(
            "\\b([A-Z][\\w$]*)(?:\\s*<[^<>;(){}]*>)?\\s+([a-zA-Z_$][\\w$]*)\\s*(?=[;=,)])");

    /** 필드·파라미터·지역 변수 이름 → 선언 타입(간단한 이름). */
    public static @NotNull Map<String, String> varTypes(@NotNull String text) {
        String m = mask(text);
        Map<String, String> out = new LinkedHashMap<>();
        Matcher mt = DECL.matcher(m);
        while (mt.find()) {
            out.putIfAbsent(mt.group(2), mt.group(1));
        }
        return out;
    }

    private static final Pattern VAR_CALL = Pattern.compile(
            "(?<![\\w$.])(?:this\\s*\\.\\s*)?([a-zA-Z_$][\\w$]*)\\s*\\.\\s*([a-zA-Z_$][\\w$]*)\\s*\\(");

    /** 그 범위 안에서 {@code var.method(} 꼴 호출 가운데 var 의 타입이 조건에 맞는 것. */
    public static @NotNull List<Call> callsIn(@NotNull String text, int from, int to,
                                             @NotNull Map<String, String> types,
                                             @NotNull Predicate<String> typeOk) {
        String m = mask(text);
        List<Call> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Matcher mt = VAR_CALL.matcher(m);
        mt.region(Math.max(0, from), Math.min(m.length(), to));
        while (mt.find()) {
            String type = types.get(mt.group(1));
            if (type == null || !typeOk.test(type)) continue;
            if (seen.add(type + "#" + mt.group(2))) out.add(new Call(type, mt.group(2), mt.start(2)));
        }
        return out;
    }

    /** 그 범위 안에서 같은 클래스의 다른 메서드를 이름만으로 부르는 것({@code foo(} 또는 {@code this.foo(}). */
    public static @NotNull List<Method> localCallsIn(@NotNull String text, @NotNull Method in) {
        List<Method> all = methods(text);
        String m = mask(text);
        Matcher mt = Pattern.compile("(?<![\\w$])(?:(this)\\s*\\.\\s*)?([a-zA-Z_$][\\w$]*)\\s*\\(").matcher(m);
        mt.region(in.bodyStart(), in.bodyEnd());
        List<Method> out = new ArrayList<>();
        while (mt.find()) {
            String name = mt.group(2);
            int s = mt.start(2);
            // 앞이 '.' 이면 다른 객체의 메서드입니다(this. 는 위에서 따로 받음).
            if (mt.group(1) == null && s > 0 && m.charAt(s - 1) == '.') continue;
            if (name.equals(in.name()) || NOT_METHOD.contains(name)) continue;
            for (Method cand : all) {
                if (cand.name().equals(name) && !out.contains(cand)) {
                    out.add(cand);
                    break;
                }
            }
        }
        return out;
    }

    // ---------- 타입 ----------

    /** {@code package a.b.c;} 의 a.b.c. 없으면 빈 글자. */
    public static @NotNull String packageOf(@NotNull String text) {
        Matcher mt = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE).matcher(mask(text));
        return mt.find() ? mt.group(1) : "";
    }

    /** 그 이름으로 선언된 것이 인터페이스인지. */
    public static boolean isInterface(@NotNull String text, @NotNull String simpleName) {
        return Pattern.compile("\\binterface\\s+" + Pattern.quote(simpleName) + "\\b").matcher(mask(text)).find();
    }

    /** {@code class X extends Y} 의 Y(간단한 이름). 없으면 null. */
    public static @Nullable String superclassOf(@NotNull String text, @NotNull String simpleName) {
        Matcher mt = Pattern.compile("\\bclass\\s+" + Pattern.quote(simpleName)
                + "\\b(?:\\s*<[^{]*?>)?\\s+extends\\s+([\\w.]+)").matcher(mask(text));
        if (!mt.find()) return null;
        String s = mt.group(1);
        int dot = s.lastIndexOf('.');
        return dot >= 0 ? s.substring(dot + 1) : s;
    }

    // ---------- 문자열 계산 ----------

    private static final Pattern STRING_CONST = Pattern.compile(
            "\\bString\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*([^;]+?)\\s*;");
    private static final Pattern STRING_GETTER = Pattern.compile(
            "\\bString\\s+([A-Za-z_$][\\w$]*)\\s*\\(\\s*\\)\\s*\\{\\s*return\\s+([^;]+?)\\s*;\\s*}");

    /**
     * 그 파일의 문자열 상수(와 인자 없이 문자열을 돌려주는 메서드) 식.
     * 계산은 {@link #eval} 이 합니다 — 상수가 다른 상수를 쓰는 경우가 있어서입니다.
     * 메서드는 {@code name()} 으로 담습니다.
     */
    public static @NotNull Map<String, String> stringExprs(@NotNull String text) {
        String s = stripComments(text);
        Map<String, String> out = new LinkedHashMap<>();
        Matcher mt = STRING_CONST.matcher(s);
        while (mt.find()) out.putIfAbsent(mt.group(1), mt.group(2));
        mt = STRING_GETTER.matcher(s);
        while (mt.find()) out.putIfAbsent(mt.group(1) + "()", mt.group(2));
        return out;
    }

    private static final Pattern LITERAL = Pattern.compile("^\"((?:[^\"\\\\]|\\\\.)*)\"$");

    /**
     * 문자열 식을 계산합니다. {@code "a." + NS + "b"}, {@code this.NS}, {@code Other.NS},
     * {@code getNamespace()} 를 받습니다. 이름은 resolve 가 식으로 바꿔 주고(못 하면 null),
     * 그 식도 다시 계산합니다. 하나라도 모르면 null 입니다.
     */
    public static @Nullable String eval(@NotNull String expr, @NotNull Function<String, String> resolve) {
        return eval(expr, resolve, 0);
    }

    private static String eval(String expr, Function<String, String> resolve, int depth) {
        if (depth > 8) return null;
        StringBuilder sb = new StringBuilder();
        for (String raw : splitPlus(expr)) {
            String part = raw.trim();
            while (part.startsWith("(") && part.endsWith(")")
                    && matching(mask(part), 0, '(', ')') == part.length() - 1) {
                part = part.substring(1, part.length() - 1).trim();
            }
            if (part.isEmpty()) return null;
            Matcher lit = LITERAL.matcher(part);
            if (lit.matches()) {
                sb.append(unescape(lit.group(1)));
                continue;
            }
            String name = part.replaceFirst("^this\\s*\\.\\s*", "").replaceAll("\\s+", "");
            // X.class.getName() 은 X 의 전체 이름입니다. resolve 에 "X.class" 로 묻습니다.
            Matcher cls = Pattern.compile("([\\w$]+)\\.class\\.getName\\(\\)").matcher(name);
            if (cls.matches()) name = cls.group(1) + ".class";
            if (!name.matches("[\\w$]+(\\.[\\w$]+)?(\\(\\))?")) return null;
            String sub = resolve.apply(name);
            if (sub == null) return null;
            String v = eval(sub, resolve, depth + 1);
            if (v == null) return null;
            sb.append(v);
        }
        return sb.toString();
    }

    /** 맨 바깥의 + 로 나눕니다(문자열·괄호 안의 + 는 그대로). */
    static @NotNull List<String> splitPlus(@NotNull String expr) {
        String m = mask(expr);
        List<String> out = new ArrayList<>();
        int depth = 0, start = 0;
        for (int i = 0; i < m.length(); i++) {
            char c = m.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == '+' && depth == 0) {
                out.add(expr.substring(start, i));
                start = i + 1;
            }
        }
        out.add(expr.substring(start));
        return out;
    }

    private static String unescape(String s) {
        return s.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    /** 이름이 잘 알려진 쿼리 실행 메서드(MyBatis SqlSession, iBatis SqlMapClient, eGov 추상 DAO). */
    public static final Set<String> SQL_METHODS = Set.of(
            "selectOne", "selectList", "selectMap", "selectCursor", "select", "insert", "update", "delete",
            "queryForObject", "queryForList", "queryForMap", "queryForPaginatedList", "queryWithRowHandler",
            "selectByPk", "list", "listWithPaging", "selectListWithPaging", "selectPagingList");

    private static final Pattern SQL_LIKE = Pattern.compile(
            "(?i)^(select|insert|update|delete|merge|query|list|exec|execute|save|count|call|batch)\\w*$");

    /**
     * 그 메서드 본문에서 쿼리를 부르는 호출들. 첫 인자를 문자열로 계산할 수 있는 것만 돌려줍니다.
     * 메서드 이름이 {@link #SQL_METHODS} 에 있으면 strict, 이름이 비슷하기만 하면 strict 가 아닙니다.
     * strict 가 아닌 것은 부르는 쪽이 매퍼 XML 에서 실제로 찾았을 때만 씁니다.
     */
    public static @NotNull List<SqlCall> sqlCallsIn(@NotNull String text, @NotNull Method in,
                                                  @NotNull Function<String, String> resolve) {
        String m = mask(text);
        List<SqlCall> out = new ArrayList<>();
        Matcher mt = Pattern.compile("(?<![\\w$])([a-zA-Z_$][\\w$]*)\\s*\\(").matcher(m);
        mt.region(in.bodyStart(), in.bodyEnd());
        while (mt.find()) {
            String name = mt.group(1);
            boolean strict = SQL_METHODS.contains(name);
            if (!strict && !SQL_LIKE.matcher(name).matches()) continue;
            int open = mt.end() - 1;
            int close = matching(m, open, '(', ')');
            if (close < 0) continue;
            // 첫 인자: 맨 바깥 쉼표까지
            int depth = 0, end = close;
            for (int i = open + 1; i < close; i++) {
                char c = m.charAt(i);
                if (c == '(') depth++;
                else if (c == ')') depth--;
                else if (c == ',' && depth == 0) {
                    end = i;
                    break;
                }
            }
            String arg = text.substring(open + 1, end).trim();
            if (arg.isEmpty()) continue;
            String value = eval(arg, resolve);
            if (value == null || value.isBlank() || value.contains(" ")) continue;
            out.add(new SqlCall(name, value, mt.start(1), strict));
        }
        return out;
    }

    /**
     * 쿼리 문자열을 namespace 와 id 로 나눕니다. 마지막 점 앞이 namespace 입니다.
     * 점이 없으면 namespace 는 null 입니다(iBatis 의 이름공간 없는 쿼리).
     */
    public static @NotNull String[] splitSqlId(@NotNull String sqlId) {
        int dot = sqlId.lastIndexOf('.');
        if (dot <= 0 || dot == sqlId.length() - 1) return new String[]{null, sqlId};
        return new String[]{sqlId.substring(0, dot), sqlId.substring(dot + 1)};
    }

    // ---------- 매퍼 XML ----------

    /** 매퍼 XML 안의 쿼리 하나. */
    public record Statement(String namespace, String id, int offset) {
    }

    private static final Pattern NAMESPACE = Pattern.compile(
            "<(?:mapper|sqlMap)\\b[^>]*?\\bnamespace\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern STATEMENT = Pattern.compile(
            "<(select|insert|update|delete|statement|procedure)\\b[^>]*?\\bid\\s*=\\s*[\"']([^\"']+)[\"']");

    /** MyBatis {@code <mapper>}·iBatis {@code <sqlMap>} 인지. */
    public static boolean isMapperXml(@NotNull String xml) {
        return xml.contains("<mapper") || xml.contains("<sqlMap");
    }

    /** 매퍼 XML 의 namespace. 없으면 null. */
    public static @Nullable String namespaceOf(@NotNull String xml) {
        Matcher mt = NAMESPACE.matcher(xml);
        return mt.find() ? mt.group(1).trim() : null;
    }

    /** 그 id 의 쿼리 자리. 없으면 -1. 주석 안의 것은 건너뜁니다. */
    public static int statementOffset(@NotNull String xml, @NotNull String id) {
        String plain = xmlComments(xml);
        Matcher mt = STATEMENT.matcher(plain);
        while (mt.find()) {
            if (mt.group(2).trim().equals(id)) return mt.start();
        }
        return -1;
    }

    private static String xmlComments(String xml) {
        char[] out = xml.toCharArray();
        int i = 0;
        while ((i = xml.indexOf("<!--", i)) >= 0) {
            int end = xml.indexOf("-->", i + 4);
            int stop = end < 0 ? xml.length() : end + 3;
            for (int k = i; k < stop; k++) if (out[k] != '\n') out[k] = ' ';
            i = stop;
        }
        return new String(out);
    }

    /**
     * 쿼리 문자열이 그 매퍼 XML 의 쿼리를 가리키는지 보고 자리를 돌려줍니다.
     *
     * <ol>
     *   <li>namespace 가 같고 id 가 있음 — 확실합니다(score 3).</li>
     *   <li>namespace 의 마지막 조각만 같음 — 패키지가 바뀐 경우(score 2).</li>
     *   <li>점까지 통째로 id 인 쿼리(iBatis {@code id="user.selectList"}) — (score 2).</li>
     *   <li>쿼리 문자열에 점이 없고 id 만 맞음 — 이름공간 없는 iBatis(score 1).</li>
     * </ol>
     * 맞지 않으면 null.
     */
    public static @Nullable int[] match(@NotNull String xml, @NotNull String sqlId) {
        String[] parts = splitSqlId(sqlId);
        String ns = parts[0], id = parts[1];
        String xmlNs = namespaceOf(xml);
        if (ns != null && xmlNs != null) {
            int at = statementOffset(xml, id);
            if (at >= 0 && xmlNs.equals(ns)) return new int[]{at, 3};
            if (at >= 0 && last(xmlNs).equals(last(ns))) return new int[]{at, 2};
        }
        int whole = statementOffset(xml, sqlId);
        if (ns != null && whole >= 0) return new int[]{whole, 2};
        if (ns == null) {
            int at = statementOffset(xml, id);
            if (at >= 0) return new int[]{at, 1};
        }
        return null;
    }

    private static String last(String dotted) {
        int dot = dotted.lastIndexOf('.');
        return dot >= 0 ? dotted.substring(dot + 1) : dotted;
    }
}
