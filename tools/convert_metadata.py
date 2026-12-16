#!/usr/bin/env python3
"""WebSquare 메타데이터를 IDE에서 쓸 수 있는 형태로 변환."""
import json, re, os
import xml.etree.ElementTree as ET

RES = "/home/claude/extract/resource"
OUT = "/home/claude/out"

# ---------- 1. WebSquareConfig.xml -> components.json ----------
root = ET.parse(os.path.join(RES, "config/WebSquareConfig.xml")).getroot()
comps = []
for c in root.find("components"):
    d = {
        "id": c.get("id"),
        "display": c.get("display"),
        "category": c.get("category") or None,
        "namespaceURI": c.get("namespaceURI"),
        "realType": c.get("realType") or None,
        "render": c.get("render") or None,
        "isContainer": c.get("isContainer") == "true",
        "visible": c.get("visible") != "false",
        "deprecated": bool(c.get("deprecated")),
        "developer": c.get("developer") or None,
        "summary": c.get("summary") or None,
        "description": c.get("componentDesc") or None,
        "properties": [],
        "events": [],
        "parents": [],
    }
    props = c.find("properties")
    if props is not None:
        for p in props:
            prop = {
                "name": p.get("name"),
                "type": p.get("type"),
                "required": p.get("necessary") == "yes",
                "default": p.get("default") or None,
                "description": p.get("description") or None,
            }
            opts = [o.get("value") for o in p.findall("option")]
            if opts:
                prop["options"] = opts
            d["properties"].append(prop)
    evs = c.find("events")
    if evs is not None:
        for e in evs:
            d["events"].append({
                "name": e.get("name"),
                "type": e.get("type"),
                "description": e.get("description") or None,
            })
    par = c.find("parents")
    if par is not None:
        d["parents"] = [{"id": x.get("id"), "namespaceURI": x.get("namespaceURI")}
                        for x in par]
    comps.append(d)

with open(os.path.join(OUT, "websquare-components.json"), "w", encoding="utf-8") as f:
    json.dump({"version": "5.0.4.202302081649", "components": comps},
              f, ensure_ascii=False, indent=1)

nprops = sum(len(c["properties"]) for c in comps)
nev = sum(len(c["events"]) for c in comps)
print(f"[1] websquare-components.json  : 컴포넌트 {len(comps)}개, 속성 {nprops}개, 이벤트 {nev}개")

# ---------- 2. tern WebSquare.json -> websquare.d.ts ----------
tern = json.load(open(os.path.join(RES, "APIs/tern-json/WebSquare.json")))

def ts_type(t):
    """tern 타입 표기를 TypeScript로."""
    if not isinstance(t, str):
        return "any"
    t = t.strip()
    if t.startswith("fn("):
        depth, i = 0, 3
        for i in range(3, len(t)):
            if t[i] == "(":
                depth += 1
            elif t[i] == ")":
                if depth == 0:
                    break
                depth -= 1
        args_s, rest = t[3:i], t[i + 1:]
        args = []
        if args_s.strip():
            d2, cur = 0, ""
            for ch in args_s:
                if ch in "([":
                    d2 += 1
                elif ch in ")]":
                    d2 -= 1
                if ch == "," and d2 == 0:
                    args.append(cur); cur = ""
                else:
                    cur += ch
            args.append(cur)
        parts = []
        for n, a in enumerate(args):
            a = a.strip()
            if ":" in a:
                nm, ty = a.split(":", 1)
                nm = re.sub(r"\W", "_", nm.strip()) or f"arg{n}"
            else:
                nm, ty = f"arg{n}", a
            if nm.endswith("_"):
                nm = nm.rstrip("_") or f"arg{n}"
            parts.append(f"{nm}?: {ts_type(ty.strip())}")
        ret = "void"
        m = re.search(r"->\s*(.+)$", rest)
        if m:
            ret = ts_type(m.group(1).strip())
        return f"({', '.join(parts)}) => {ret}"
    if t.startswith("[") and t.endswith("]"):
        return f"{ts_type(t[1:-1])}[]"
    if t.startswith("+"):
        return "any"
    return {"string": "string", "number": "number", "bool": "boolean",
            "?": "any", "": "any"}.get(t, "any")


def esc(name):
    return name if re.fullmatch(r"[A-Za-z_$][A-Za-z0-9_$]*", name) else f'"{name}"'


lines = ["// WebSquare 5.0.4 JS API — tern 정의에서 자동 생성",
         "// 원본: APIs/tern-json/WebSquare.json (Inswave Systems)", ""]
stats = {"ns": 0, "fn": 0, "prop": 0}


def emit(name, node, indent, inside):
    pad = "  " * indent
    if isinstance(node, str):
        ty = ts_type(node)
        if "=>" in ty:
            stats["fn"] += 1
            sig = ty.split("=>")
            lines.append(f"{pad}{esc(name)}{sig[0].strip()}: {sig[1].strip()};"
                         if inside else
                         f"{pad}function {name}{sig[0].strip()}: {sig[1].strip()};")
        else:
            stats["prop"] += 1
            lines.append(f"{pad}{esc(name)}: {ty};" if inside
                         else f"{pad}const {name}: {ty};")
        return
    if not isinstance(node, dict):
        return
    doc = node.get("!doc")
    if doc:
        first = str(doc).strip().replace("*/", "*\\/").splitlines()[0][:160]
        if first:
            lines.append(f"{pad}/** {first} */")
    t = node.get("!type")
    kids = {k: v for k, v in node.items() if not k.startswith("!")}
    if t and not kids:
        emit(name, t, indent, inside)
        return
    stats["ns"] += 1
    kw = "namespace" if not inside else esc(name) + ":"
    if inside:
        lines.append(f"{pad}{esc(name)}: {{")
    else:
        lines.append(f"{pad}namespace {name} {{")
    for k, v in kids.items():
        emit(k, v, indent + 1, inside)
    lines.append(f"{pad}}}" + (";" if inside else ""))


lines.append("declare namespace WebSquare {")
for k, v in tern.get("WebSquare", {}).items():
    if k.startswith("!"):
        continue
    emit(k, v, 1, False)
lines.append("}")
lines.append("")
if "$p" in tern:
    lines.append("// $p 헬퍼")
    lines.append("declare namespace $p {")
    for k, v in tern["$p"].items():
        if not k.startswith("!"):
            emit(k, v, 1, False)
    lines.append("}")
    lines.append("")

with open(os.path.join(OUT, "websquare.d.ts"), "w", encoding="utf-8") as f:
    f.write("\n".join(lines))
print(f"[2] websquare.d.ts             : 네임스페이스 {stats['ns']}개, "
      f"함수 {stats['fn']}개, 속성 {stats['prop']}개, {len(lines):,}행")

# ---------- 3. 컴포넌트별 함수 목록 -> api-index.json ----------
UI = os.path.join(RES, "APIs/websquare/uiplugin")
api = {}
for comp in sorted(os.listdir(UI)):
    p = os.path.join(UI, comp, f"{comp}.xml")
    if not os.path.isfile(p):
        continue
    try:
        r = ET.parse(p).getroot()
    except ET.ParseError:
        continue
    fns = []
    for vec in r.iter("vector"):
        pass
    for ht in r.iter("hashtable"):
        nm = sc = None
        params, desc = [], None
        for data in ht.findall("data"):
            k = data.get("hashkey")
            if k == "shortCutName":
                sc = data.get("value")
            elif k == "name":
                nm = data.get("value")
            elif k == "description":
                desc = data.get("value")
            elif k == "parameter":
                inner = data.find("hashtable")
                if inner is not None:
                    for pd in inner.findall("data"):
                        pht = pd.find("hashtable")
                        if pht is None:
                            continue
                        pn = pt = None
                        for x in pht.findall("data"):
                            if x.get("hashkey") == "name":
                                pn = x.get("value")
                            elif x.get("hashkey") == "type":
                                pt = x.get("value")
                        if pn:
                            params.append({"name": pn, "type": pt})
        if sc and nm:
            fns.append({"name": sc, "signature": nm,
                        "params": params or None,
                        "description": (desc or "").strip()[:300] or None})
    if fns:
        seen, uniq = set(), []
        for fn in fns:
            if fn["signature"] in seen:
                continue
            seen.add(fn["signature"])
            uniq.append(fn)
        api[comp] = uniq

with open(os.path.join(OUT, "websquare-api-index.json"), "w", encoding="utf-8") as f:
    json.dump(api, f, ensure_ascii=False, indent=1)
print(f"[3] websquare-api-index.json   : 컴포넌트 {len(api)}개, "
      f"함수 {sum(len(v) for v in api.values()):,}개")
