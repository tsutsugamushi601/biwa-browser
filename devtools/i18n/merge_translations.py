"""AI が訳した JSON を確かめて、languages モジュールの values-xx/*.xml に足す。

使い方: python3 -I devtools/i18n/merge_translations.py <訳の JSON> [<訳の JSON> ...] [--check]
  訳の JSON のファイル名は <values-xx>_<n>.json（extract_missing.py の出力と同じ名前）。
  中身は {"名前": 訳}。訳の形は元と同じ（文字列 / 文字列の並び / {quantity: 文字列}）。
  --check: 確かめるだけで書き込まない。

確かめること（だめな物は書かずに一覧に出す）:
  - 元の英語にある名前か・形（並びの数・plurals の other）が同じか
  - %1$s・%d・%% などの差し込みが英語と同じか、改行の印（バックスラッシュ + n）の数が同じか
  - 空でないか
書くときに直すこと: 本物の改行は改行の印に、& < > は XML の書き方に、
  前にバックスラッシュのない ' と " にはバックスラッシュを付ける、先頭の @ ? にもバックスラッシュを付ける。
"""
import glob, json, os, re, sys
import xml.etree.ElementTree as ET
from collections import Counter

RES = os.path.join(os.path.dirname(__file__), "..", "..", "languages", "src", "main", "res")
PH = re.compile(r"%(?:\d+\$)?[sdf]|%%")
HEADER = '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
BS = chr(92)  # バックスラッシュ
NL_MARK = BS + "n"  # Android の文字列の改行の印


def load_base():
    out = {}
    for f in sorted(glob.glob(os.path.join(RES, "values", "*.xml"))):
        root = ET.parse(f).getroot()
        if root.get("translatable") == "false":
            continue  # ファイル全体が「訳さない」
        for e in root:
            if e.tag in ("string", "string-array", "plurals") and e.get("translatable") != "false":
                if e.tag == "string":
                    v = e.text or ""
                elif e.tag == "string-array":
                    v = [i.text or "" for i in e]
                else:
                    v = {i.get("quantity"): i.text or "" for i in e}
                # 同じ名前の string と string-array があるので、種類と名前の組で見分ける
                out[(e.tag, e.get("name"))] = (os.path.basename(f), e.tag, v)
    return out


def existing_names(lang):
    names = set()
    for f in glob.glob(os.path.join(RES, lang, "*.xml")):
        for e in ET.parse(f).getroot():
            if e.get("name"):
                names.add((e.tag, e.get("name")))
    return names


def split_key(key, tr):
    """訳の JSON のキー「名前」か「名前#種類」から (種類, 名前) を出す。種類が無ければ訳の形で決める"""
    name, _, tag = key.partition("#")
    if not tag:
        tag = "string-array" if isinstance(tr, list) else "plurals" if isinstance(tr, dict) else "string"
    return tag, name


def normalize(tr):
    """AI が改行の印でなく本物の改行で書いてきた所を、印に戻す"""
    if isinstance(tr, str):
        return tr.replace(chr(13) + chr(10), chr(10)).replace(chr(10), NL_MARK)
    if isinstance(tr, list):
        return [normalize(i) for i in tr]
    if isinstance(tr, dict):
        return {k: normalize(v) for k, v in tr.items()}
    return tr


def esc(s):
    s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s = re.sub(r"(?<!\\)'", r"\\'", s)
    s = re.sub(r'(?<!\\)"', r'\\"', s)
    if s[:1] in ("@", "?"):
        s = BS + s
    return s


def check_text(en, tr):
    if not isinstance(tr, str) or not tr.strip():
        return "空か文字列でない"
    if Counter(PH.findall(en)) != Counter(PH.findall(tr)):
        return f"差し込みが違う {PH.findall(en)} → {PH.findall(tr)}"
    if en.count(NL_MARK) != tr.count(NL_MARK):
        return f"改行の数が違う {en.count(NL_MARK)} → {tr.count(NL_MARK)}"
    return None


def check(tag, en, tr):
    if tag == "string":
        return check_text(en, tr)
    if tag == "string-array":
        if not isinstance(tr, list) or len(tr) != len(en):
            return "並びの数が違う"
        for a, b in zip(en, tr):
            if a.startswith("@") and b == a:
                continue
            err = check_text(a, b)
            if err:
                return err
        return None
    if not isinstance(tr, dict) or "other" not in tr:
        return "plurals に other がない"
    return check_text(en.get("other", ""), tr["other"])


def quoted(en):
    """英語が "…" で囲んである（前後の空白を残すための Android の引用符）か"""
    return isinstance(en, str) and len(en) >= 2 and en[0] == '"' and en[-1] == '"'


def esc_like(en, tr):
    """訳を書く形にする。英語が引用符で囲んであれば、訳も（逆斜線を付けない）引用符で囲む。
    付けると「\\"」が文字として画面に出てしまう"""
    if not quoted(en):
        return esc(tr)
    inner = tr
    for q in (BS + '"', '"'):
        if inner.startswith(q) and inner.endswith(q) and len(inner) >= 2 * len(q):
            inner = inner[len(q):-len(q)]
            break
    return '"' + esc(inner) + '"'


def render(name, tag, tr, en=None):
    if tag == "string":
        return f'    <string name="{name}">{esc_like(en, tr)}</string>\n'
    if tag == "string-array":
        ens = en if isinstance(en, list) and len(en) == len(tr) else [None] * len(tr)
        items = "".join(f"        <item>{esc_like(e, i)}</item>\n" for e, i in zip(ens, tr))
        return f'    <string-array name="{name}">\n{items}    </string-array>\n'
    items = "".join(f'        <item quantity="{q}">{esc(v)}</item>\n' for q, v in tr.items())
    return f'    <plurals name="{name}">\n{items}    </plurals>\n'


def main():
    args = sys.argv[1:]
    dry = "--check" in args
    files = [a for a in args if a != "--check"]
    base = load_base()
    by_lang = {}
    for path in files:
        lang = re.match(r"(values-[\w-]+?)_\d+\.json$", os.path.basename(path)).group(1)
        with open(path, encoding="utf-8") as fp:
            by_lang.setdefault(lang, {}).update(json.load(fp))
    bad_total = 0
    for lang, trs in by_lang.items():
        have = existing_names(lang) if os.path.isdir(os.path.join(RES, lang)) else set()
        add, bad = {}, []
        for key, tr in trs.items():
            tag, name = split_key(key, tr)
            if (tag, name) not in base:
                bad.append((key, "元の英語にない名前"))
                continue
            if (tag, name) in have:
                continue
            fname, tag, en = base[(tag, name)]
            tr = normalize(tr)
            err = check(tag, en, tr)
            if err:
                bad.append((key, err))
                continue
            add.setdefault(fname, []).append(render(name, tag, tr, en))
        bad_total += len(bad)
        print(f"{lang}: 足す {sum(len(v) for v in add.values())} / だめ {len(bad)}")
        for name, err in bad:
            print(f"  ✗ {name}: {err}")
        if dry:
            continue
        os.makedirs(os.path.join(RES, lang), exist_ok=True)
        for fname, blocks in add.items():
            path = os.path.join(RES, lang, fname)
            if os.path.exists(path):
                with open(path, encoding="utf-8") as fp:
                    text = fp.read()
                i = text.rindex("</resources>")
                text = text[:i] + "".join(blocks) + text[i:]
            else:
                text = HEADER + "".join(blocks) + "</resources>\n"
            with open(path, "w", encoding="utf-8", newline="\n") as fp:
                fp.write(text)
            ET.parse(path)  # 書いた後に XML として読めるか
    sys.exit(1 if bad_total else 0)


if __name__ == "__main__":
    main()
