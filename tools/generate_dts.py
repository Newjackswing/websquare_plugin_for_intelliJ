#!/usr/bin/env python3
"""tern WebSquare.json -> 제대로 된 websquare.d.ts
- !type 에서 파라미터 이름/타입
- !doc 의 **Return:** 절에서 리턴 타입
- !doc 의 ```Type:Y|N``` 에서 파라미터 필수/옵션
- uiplugin 컴포넌트는 interface 로 (인스턴스 사용 지원)
"""
import json, re, os

RES = "/home/claude/extract/resource"
OUT = "/home/claude/out"
tern = json.load(open(os.path.join(RES, "APIs/tern-json/WebSquare.json")))

TYPEMAP = {
    "string": "string", "number": "number", "bool": "boolean", "boolean": "boolean",
    "str": "string", "int": "number", "integer": "number", "float": "number",
    "array": "any[]", "json": "any", "object": "any", "function": "Function",
    "element": "Element", "xml element": "Element", "xml": "Element",
    "node": "Node", "nodelist": "NodeList", "date": "Date",
    "regexp": "RegExp", "void": "void", "undefined": "void", "any": "any",
}

def map_doc_type(s):
    if not s:
        return "any"
    s = s.strip().strip("`").strip()
    s = re.sub(r"\s*\(.*?\)\s*$", "", s).strip()
    if not s:
        return "any"
    low = s.lower()
    if low in TYPEMAP:
        return TYPEMAP[low]
    if low.endswith(" array") or low.endswith("[]"):
        base = map_doc_type(low.replace("[]", "").replace(" array", ""))
        return f"{base}[]"
    if "|" in s or " or " in low:
        parts = re.split(r"\||\bor\b", s)
        mapped = {map_doc_type(p) for p in parts if p.strip()}
        mapped.discard("any")
        return " | ".join(sorted(mapped)) if mapped else "any"
    if low.startswith("websquare") or low.startswith("+"):
        return "any"
    return "any"

def map_tern_type(t):
    t = (t or "").strip()
    if t.startswith("+"):
        return "any"
    if t.startswith("[") and t.endswith("]"):
        return f"{map_tern_type(t[1:-1])}[]"
    return TYPEMAP.get(t.lower(), "any")

def split_args(s):
    out, depth, cur = [], 0, ""
    for ch in s:
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        if ch == "," and depth == 0:
            out.append(cur); cur = ""
        else:
            cur += ch
    if cur.strip():
        out.append(cur)
    return out

def parse_fn(t):
    """fn(a: number, b: string) -> [(name, tstype)]"""
    m = re.match(r"^fn\((.*)\)\s*(?:->\s*(.*))?$", t, re.S)
    if not m:
        return [], None
    args = []
    for i, a in enumerate(split_args(m.group(1))):
        a = a.strip()
        if ":" in a:
            nm, ty = a.split(":", 1)
        else:
            nm, ty = f"arg{i}", a
        raw = nm.strip()
        nm = safe_param(raw, i)
        args.append((nm, map_tern_type(ty.strip()), raw))
    return args, (map_tern_type(m.group(2)) if m.group(2) else None)

def parse_doc(doc):
    """!doc 에서 리턴타입, 파라미터 필수여부, 요약, 샘플 추출"""
    if not doc:
        return {"ret": None, "req": {}, "summary": "", "deprecated": False, "since": None}
    summary = doc.split("\n\n")[0].strip()
    ret = None
    m = re.search(r"\*\*Return(?:s)?:\*\*\s*\n+\s*```(.+?)```", doc, re.S)
    if m:
        ret = map_doc_type(m.group(1))
    req = {}
    for pm in re.finditer(r"```(\w+)```\s*-\s*```([^`]*?):([YNyn])```", doc):
        req[pm.group(1)] = pm.group(3).upper() == "Y"
    since = None
    sm = re.search(r"\*\*Since:\*\*\s*\n+\s*([^\n]+)", doc)
    if sm:
        since = sm.group(1).strip()
    return {"ret": ret, "req": req, "summary": summary,
            "deprecated": bool(re.search(r"\*\*Deprecated", doc, re.I)), "since": since}

def jsdoc(pad, info, params):
    s = info["summary"]
    if not s and not info["deprecated"]:
        return []
    out = [f"{pad}/**"]
    for ln in (s or "").replace("*/", "*\\/").splitlines():
        ln = ln.strip()
        if ln:
            out.append(f"{pad} * {ln}")
    for item in params:
        nm, raw = item[0], (item[2] if len(item) > 2 else item[0])
        if raw in info["req"] and not info["req"][raw]:
            out.append(f"{pad} * @param {nm} (옵션)")
    if info["ret"] and info["ret"] != "void":
        out.append(f"{pad} * @returns {info['ret']}")
    if info["deprecated"]:
        out.append(f"{pad} * @deprecated")
    out.append(f"{pad} */")
    return out if len(out) > 2 else []

RESERVED = {
    "function", "class", "new", "delete", "typeof", "instanceof", "in", "of",
    "for", "if", "else", "do", "while", "switch", "case", "default", "break",
    "continue", "return", "throw", "try", "catch", "finally", "var", "let",
    "const", "this", "super", "null", "true", "false", "void", "with",
    "export", "import", "extends", "enum", "interface", "package", "private",
    "protected", "public", "static", "yield", "await", "debugger", "number",
}

def safe_param(n, i=0):
    n = re.sub(r"\W", "", n or "") or f"arg{i}"
    if re.match(r"^\d", n):
        n = "_" + n
    if n in RESERVED:
        n = "_" + n
    return n

ident = re.compile(r"^[A-Za-z_$][A-Za-z0-9_$]*$")
def key(n):
    return n if ident.match(n) else f'"{n}"'

stats = {"iface": 0, "ns": 0, "method": 0, "ret_known": 0}

def members(node, pad):
    """dict -> interface/namespace 본문 줄 목록 (멤버 형태)"""
    out = []
    for k, v in node.items():
        if k.startswith("!"):
            continue
        if isinstance(v, str):
            v = {"!type": v}
        if not isinstance(v, dict):
            continue
        t = v.get("!type")
        kids = {kk: vv for kk, vv in v.items() if not kk.startswith("!")}
        info = parse_doc(v.get("!doc"))
        if t and str(t).startswith("fn("):
            args, ret = parse_fn(t)
            ret = info["ret"] or ret or "void"
            if ret != "void":
                stats["ret_known"] += 1
            stats["method"] += 1
            out += jsdoc(pad, info, args)
            sig = ", ".join(
                f"{nm}{'' if info['req'].get(raw, True) else '?'}: {ty}"
                for nm, ty, raw in args)
            out.append(f"{pad}{key(k)}({sig}): {ret};")
        elif kids:
            stats["ns"] += 1
            out += jsdoc(pad, info, [])
            out.append(f"{pad}{key(k)}: {{")
            out += members(v, pad + "  ")
            out.append(f"{pad}}};")
        else:
            ty = map_tern_type(t) if t else "any"
            out += jsdoc(pad, info, [])
            out.append(f"{pad}{key(k)}: {ty};")
    return out

L = ["// WebSquare 5.0.4 JavaScript API 타입 정의",
     "// 원본 APIs/tern-json/WebSquare.json (저작권: Inswave Systems) 에서 자동 생성",
     "// 배포 금지 — 각자 설치한 WebSquare 폴더에서 생성해 쓰십시오.",
     ""]

ws = tern.get("WebSquare", {})
uiplugin = ws.get("uiplugin", {})

# uiplugin 컴포넌트는 interface 로
L.append("declare namespace WebSquare {")
L.append("  namespace uiplugin {")
for comp, node in uiplugin.items():
    if comp.startswith("!") or not isinstance(node, dict):
        continue
    stats["iface"] += 1
    info = parse_doc(node.get("!doc"))
    L += jsdoc("    ", info, [])
    L.append(f"    interface {comp} {{")
    L += members(node, "      ")
    L.append("    }")
L.append("  }")

# 나머지 네임스페이스
for k, v in ws.items():
    if k.startswith("!") or k == "uiplugin":
        continue
    if not isinstance(v, dict):
        continue
    info = parse_doc(v.get("!doc"))
    L += jsdoc("  ", info, [])
    L.append(f"  namespace {k} {{")
    for kk, vv in v.items():
        if kk.startswith("!"):
            continue
        if isinstance(vv, str):
            vv = {"!type": vv}
        if not isinstance(vv, dict):
            continue
        t = vv.get("!type")
        kids = {a: b for a, b in vv.items() if not a.startswith("!")}
        i2 = parse_doc(vv.get("!doc"))
        if t and str(t).startswith("fn("):
            args, ret = parse_fn(t)
            ret = i2["ret"] or ret or "void"
            if ret != "void":
                stats["ret_known"] += 1
            stats["method"] += 1
            L += jsdoc("    ", i2, args)
            sig = ", ".join(f"{nm}{'' if i2['req'].get(raw, True) else '?'}: {ty}"
                            for nm, ty, raw in args)
            L.append(f"    function {kk}({sig}): {ret};")
        elif kids:
            stats["ns"] += 1
            L += jsdoc("    ", i2, [])
            L.append(f"    namespace {kk} {{")
            L += [("  " + x) if x.strip() else x for x in
                  [l.replace("  ", "    ", 1) for l in members(vv, "    ")]]
            L.append("    }")
        else:
            L += jsdoc("    ", i2, [])
            L.append(f"    const {kk}: {map_tern_type(t) if t else 'any'};")
    L.append("  }")
L.append("}")
L.append("")

if "$p" in tern and isinstance(tern["$p"], dict):
    L.append("// $p — WebSquare 공통 헬퍼 (실제 사용: $p.dateDiff(...), $p.data.get(...))")
    L.append("declare const $p: {")
    L += members(tern["$p"], "  ")
    L.append("};")
    L.append("")

with open(os.path.join(OUT, "websquare.d.ts"), "w", encoding="utf-8") as f:
    f.write("\n".join(L))

print(f"websquare.d.ts  : {len(L):,}행")
print(f"  컴포넌트 interface : {stats['iface']}개")
print(f"  중첩 네임스페이스  : {stats['ns']}개")
print(f"  메서드/함수        : {stats['method']:,}개")
print(f"  리턴타입 확보      : {stats['ret_known']:,}개 "
      f"({stats['ret_known']*100//max(stats['method'],1)}%)")
