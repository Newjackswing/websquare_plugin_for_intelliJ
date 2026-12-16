package com.websquare.idea.js;

import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * tern 형식 WebSquare.json 을 TypeScript 선언 파일로 변환합니다.
 *
 * tern 의 !type 에는 리턴 타입이 없고(전부 fn(...) 형태), 리턴 타입과
 * 파라미터 필수여부는 !doc 마크다운의 **Return:** / ```Type:Y|N``` 에 들어 있어
 * 그쪽을 함께 파싱합니다.
 */
public final class DtsGenerator {

    private static final Map<String, String> TYPEMAP = Map.ofEntries(
            Map.entry("string", "string"), Map.entry("number", "number"),
            Map.entry("bool", "boolean"), Map.entry("boolean", "boolean"),
            Map.entry("str", "string"), Map.entry("int", "number"),
            Map.entry("integer", "number"), Map.entry("float", "number"),
            Map.entry("array", "any[]"), Map.entry("json", "any"),
            Map.entry("object", "any"), Map.entry("function", "Function"),
            Map.entry("element", "Element"), Map.entry("xml element", "Element"),
            Map.entry("xml", "Element"), Map.entry("node", "Node"),
            Map.entry("nodelist", "NodeList"), Map.entry("date", "Date"),
            Map.entry("regexp", "RegExp"), Map.entry("void", "void"),
            Map.entry("undefined", "void"), Map.entry("any", "any"));

    private static final Set<String> RESERVED = Set.of(
            "function", "class", "new", "delete", "typeof", "instanceof", "in", "of",
            "for", "if", "else", "do", "while", "switch", "case", "default", "break",
            "continue", "return", "throw", "try", "catch", "finally", "var", "let",
            "const", "this", "super", "null", "true", "false", "void", "with",
            "export", "import", "extends", "enum", "interface", "package", "private",
            "protected", "public", "static", "yield", "await", "debugger", "number");

    private static final Pattern IDENT = Pattern.compile("^[A-Za-z_$][A-Za-z0-9_$]*$");
    private static final Pattern FN = Pattern.compile("^fn\\((.*)\\)\\s*(?:->\\s*(.*))?$", Pattern.DOTALL);
    private static final Pattern RET_DOC = Pattern.compile("\\*\\*Returns?:\\*\\*\\s*\\n+\\s*```(.+?)```", Pattern.DOTALL);
    private static final Pattern PARAM_DOC = Pattern.compile("```(\\w+)```\\s*-\\s*```([^`]*?):([YNyn])```");
    private static final Pattern DEPRECATED = Pattern.compile("\\*\\*Deprecated", Pattern.CASE_INSENSITIVE);

    public int interfaces, namespaces, methods, returnsKnown;

    private final List<String> out = new ArrayList<>();

    public String generate(Map<String, Object> tern) {
        out.clear();
        interfaces = namespaces = methods = returnsKnown = 0;

        out.add("// WebSquare JavaScript API 타입 정의 — 자동 생성");
        out.add("// 원본: WebSquare.json (저작권: Inswave Systems)");
        out.add("// 설치된 WebSquare 폴더에서 생성된 파일입니다. 외부 배포 금지.");
        out.add("");

        Map<String, Object> ws = Json.asMap(tern.get("WebSquare"));
        if (ws == null) ws = Map.of();
        Map<String, Object> uiplugin = Json.asMap(ws.get("uiplugin"));

        out.add("declare namespace WebSquare {");
        if (uiplugin != null) {
            out.add("  namespace uiplugin {");
            for (Map.Entry<String, Object> e : uiplugin.entrySet()) {
                if (e.getKey().startsWith("!")) continue;
                Map<String, Object> node = Json.asMap(e.getValue());
                if (node == null) continue;
                interfaces++;
                Doc d = parseDoc(Json.asString(node.get("!doc")));
                jsdoc("    ", d, List.of());
                out.add("    interface " + e.getKey() + " {");
                members(node, "      ");
                out.add("    }");
            }
            out.add("  }");
        }
        for (Map.Entry<String, Object> e : ws.entrySet()) {
            String k = e.getKey();
            if (k.startsWith("!") || "uiplugin".equals(k)) continue;
            Map<String, Object> node = Json.asMap(e.getValue());
            if (node == null) continue;
            Doc d = parseDoc(Json.asString(node.get("!doc")));
            jsdoc("  ", d, List.of());
            out.add("  namespace " + k + " {");
            declMembers(node, "    ");
            out.add("  }");
        }
        out.add("}");
        out.add("");

        Map<String, Object> dollarP = Json.asMap(tern.get("$p"));
        if (dollarP != null) {
            out.add("// $p — 공통 헬퍼. 실제 사용: $p.dateDiff(...), $p.data.get(...)");
            out.add("declare const $p: {");
            members(dollarP, "  ");
            out.add("};");
            out.add("");
        }
        return String.join("\n", out);
    }

    /** interface / object literal 안쪽 멤버 (메서드 시그니처 문법). */
    private void members(Map<String, Object> node, String pad) {
        for (Map.Entry<String, Object> e : node.entrySet()) {
            String k = e.getKey();
            if (k.startsWith("!")) continue;
            Map<String, Object> v = normalize(e.getValue());
            if (v == null) continue;
            String type = Json.asString(v.get("!type"));
            Map<String, Object> kids = kids(v);
            Doc d = parseDoc(Json.asString(v.get("!doc")));

            if (type != null && type.startsWith("fn(")) {
                List<Arg> args = parseFn(type);
                String ret = resolveRet(d, type);
                methods++;
                if (!"void".equals(ret)) returnsKnown++;
                jsdoc(pad, d, args);
                out.add(pad + key(k) + "(" + sig(args, d) + "): " + ret + ";");
            } else if (!kids.isEmpty()) {
                namespaces++;
                jsdoc(pad, d, List.of());
                out.add(pad + key(k) + ": {");
                members(v, pad + "  ");
                out.add(pad + "};");
            } else {
                jsdoc(pad, d, List.of());
                out.add(pad + key(k) + ": " + mapTern(type) + ";");
            }
        }
    }

    /** namespace 안쪽 멤버 (function / const / namespace 선언 문법). */
    private void declMembers(Map<String, Object> node, String pad) {
        for (Map.Entry<String, Object> e : node.entrySet()) {
            String k = e.getKey();
            if (k.startsWith("!")) continue;
            Map<String, Object> v = normalize(e.getValue());
            if (v == null) continue;
            String type = Json.asString(v.get("!type"));
            Map<String, Object> kids = kids(v);
            Doc d = parseDoc(Json.asString(v.get("!doc")));

            if (type != null && type.startsWith("fn(")) {
                List<Arg> args = parseFn(type);
                String ret = resolveRet(d, type);
                methods++;
                if (!"void".equals(ret)) returnsKnown++;
                jsdoc(pad, d, args);
                if (IDENT.matcher(k).matches()) {
                    out.add(pad + "function " + k + "(" + sig(args, d) + "): " + ret + ";");
                } else {
                    out.add(pad + "const " + safeName(k) + ": ("
                            + sig(args, d) + ") => " + ret + ";");
                }
            } else if (!kids.isEmpty()) {
                namespaces++;
                jsdoc(pad, d, List.of());
                if (IDENT.matcher(k).matches()) {
                    out.add(pad + "namespace " + k + " {");
                    declMembers(v, pad + "  ");
                    out.add(pad + "}");
                } else {
                    out.add(pad + "const " + safeName(k) + ": {");
                    members(v, pad + "  ");
                    out.add(pad + "};");
                }
            } else {
                jsdoc(pad, d, List.of());
                out.add(pad + "const " + safeName(k) + ": " + mapTern(type) + ";");
            }
        }
    }

    private String resolveRet(Doc d, String ternType) {
        if (d.ret != null) return d.ret;
        Matcher m = FN.matcher(ternType);
        if (m.matches() && m.group(2) != null && !m.group(2).isBlank()) {
            return mapTern(m.group(2).trim());
        }
        return "void";
    }

    private String sig(List<Arg> args, Doc d) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) sb.append(", ");
            Arg a = args.get(i);
            boolean required = d.required.getOrDefault(a.raw, Boolean.TRUE);
            sb.append(a.name).append(required ? "" : "?").append(": ").append(a.type);
        }
        return sb.toString();
    }

    private void jsdoc(String pad, Doc d, List<Arg> args) {
        if ((d.summary == null || d.summary.isBlank()) && !d.deprecated) return;
        List<String> body = new ArrayList<>();
        if (d.summary != null) {
            for (String ln : d.summary.split("\n")) {
                String t = ln.trim().replace("*/", "*\\/");
                if (!t.isEmpty()) body.add(pad + " * " + t);
            }
        }
        for (Arg a : args) {
            if (Boolean.FALSE.equals(d.required.get(a.raw))) {
                body.add(pad + " * @param " + a.name + " (옵션)");
            }
        }
        if (d.ret != null && !"void".equals(d.ret)) body.add(pad + " * @returns " + d.ret);
        if (d.deprecated) body.add(pad + " * @deprecated");
        if (body.isEmpty()) return;
        out.add(pad + "/**");
        out.addAll(body);
        out.add(pad + " */");
    }

    // ---------- 파싱 ----------

    private static final class Arg {
        final String name, type, raw;
        Arg(String name, String type, String raw) {
            this.name = name; this.type = type; this.raw = raw;
        }
    }

    private static final class Doc {
        String summary;
        String ret;
        boolean deprecated;
        final Map<String, Boolean> required = new HashMap<>();
    }

    private static Doc parseDoc(@Nullable String doc) {
        Doc d = new Doc();
        if (doc == null) return d;
        int cut = doc.indexOf("\n\n");
        d.summary = (cut > 0 ? doc.substring(0, cut) : doc).trim();
        Matcher r = RET_DOC.matcher(doc);
        if (r.find()) d.ret = mapDocType(r.group(1));
        Matcher p = PARAM_DOC.matcher(doc);
        while (p.find()) {
            d.required.put(p.group(1), p.group(3).equalsIgnoreCase("Y"));
        }
        d.deprecated = DEPRECATED.matcher(doc).find();
        return d;
    }

    private static List<Arg> parseFn(String type) {
        List<Arg> args = new ArrayList<>();
        Matcher m = FN.matcher(type);
        if (!m.matches()) return args;
        List<String> parts = splitArgs(m.group(1));
        for (int i = 0; i < parts.size(); i++) {
            String a = parts.get(i).trim();
            if (a.isEmpty()) continue;
            String raw, ty;
            int c = a.indexOf(':');
            if (c >= 0) {
                raw = a.substring(0, c).trim();
                ty = a.substring(c + 1).trim();
            } else {
                raw = "arg" + i;
                ty = a;
            }
            args.add(new Arg(safeParam(raw, i), mapTern(ty), raw));
        }
        return args;
    }

    private static List<String> splitArgs(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (ch == '(' || ch == '[' || ch == '{') depth++;
            else if (ch == ')' || ch == ']' || ch == '}') depth--;
            if (ch == ',' && depth == 0) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        if (!cur.toString().isBlank()) out.add(cur.toString());
        return out;
    }

    private static String mapTern(@Nullable String t) {
        if (t == null) return "any";
        t = t.trim();
        if (t.isEmpty() || t.startsWith("+")) return "any";
        if (t.startsWith("[") && t.endsWith("]")) {
            return mapTern(t.substring(1, t.length() - 1)) + "[]";
        }
        return TYPEMAP.getOrDefault(t.toLowerCase(Locale.ROOT), "any");
    }

    private static String mapDocType(@Nullable String s) {
        if (s == null) return "any";
        String t = s.trim().replaceAll("^`+|`+$", "").trim();
        t = t.replaceAll("\\s*\\(.*?\\)\\s*$", "").trim();
        if (t.isEmpty()) return "any";
        String low = t.toLowerCase(Locale.ROOT);
        if (TYPEMAP.containsKey(low)) return TYPEMAP.get(low);
        if (low.endsWith(" array") || low.endsWith("[]")) {
            return mapDocType(low.replace("[]", "").replace(" array", "")) + "[]";
        }
        if (t.contains("|") || low.contains(" or ")) {
            TreeSet<String> set = new TreeSet<>();
            for (String p : t.split("\\||\\bor\\b")) {
                if (p.isBlank()) continue;
                String m = mapDocType(p);
                if (!"any".equals(m)) set.add(m);
            }
            return set.isEmpty() ? "any" : String.join(" | ", set);
        }
        return "any";
    }

    private static @Nullable Map<String, Object> normalize(@Nullable Object v) {
        if (v instanceof String s) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("!type", s);
            return m;
        }
        return Json.asMap(v);
    }

    private static Map<String, Object> kids(Map<String, Object> node) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : node.entrySet()) {
            if (!e.getKey().startsWith("!")) m.put(e.getKey(), e.getValue());
        }
        return m;
    }

    private static String key(String n) {
        return IDENT.matcher(n).matches() ? n : "\"" + n.replace("\"", "\\\"") + "\"";
    }

    private static String safeName(String n) {
        String x = n.replaceAll("\\W", "");
        if (x.isEmpty()) x = "_";
        if (Character.isDigit(x.charAt(0))) x = "_" + x;
        return RESERVED.contains(x) ? "_" + x : x;
    }

    private static String safeParam(@Nullable String n, int i) {
        String x = (n == null ? "" : n).replaceAll("\\W", "");
        if (x.isEmpty()) x = "arg" + i;
        if (Character.isDigit(x.charAt(0))) x = "_" + x;
        return RESERVED.contains(x) ? "_" + x : x;
    }
}
