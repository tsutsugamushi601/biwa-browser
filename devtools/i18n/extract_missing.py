"""languages モジュールの訳で足りない文字列を、言語ごとに JSON へ書き出す（AI に訳させる元）。

使い方: python3 -I devtools/i18n/extract_missing.py <出力フォルダ> <values-xx> [<values-yy> ...] [--chunk 250]
出力: <出力フォルダ>/<values-xx>_<n>.json  中身は [{"name","type","en","ja"}]
  type: string / string-array（en/ja は文字列の並び）/ plurals（en/ja は {quantity: 文字列}）
"""
import glob, json, os, sys
import xml.etree.ElementTree as ET

RES = os.path.join(os.path.dirname(__file__), "..", "..", "languages", "src", "main", "res")


def value_of(e):
    if e.tag == "string":
        return e.text or ""
    if e.tag == "string-array":
        return [i.text or "" for i in e]
    return {i.get("quantity"): i.text or "" for i in e}


def skip(en):
    """訳さなくてよい物: 別の文字列を指すだけの物（@string/…）と、アプリの名前"""
    vals = en if isinstance(en, list) else list(en.values()) if isinstance(en, dict) else [en]
    return all(v.startswith("@") for v in vals) or en == "Biwa Browser"


def load(folder, translatable_only=True):
    out = {}
    for f in sorted(glob.glob(os.path.join(RES, folder, "*.xml"))):
        root = ET.parse(f).getroot()
        if translatable_only and root.get("translatable") == "false":
            continue  # ファイル全体が「訳さない」
        for e in root:
            if e.tag not in ("string", "string-array", "plurals"):
                continue
            if translatable_only and e.get("translatable") == "false":
                continue
            # 同じ名前の string と string-array がある（例 action_tab_list_pref）ので、種類と名前の組で見分ける
            out[(e.tag, e.get("name"))] = (os.path.basename(f), e)
    return out


def main():
    args = sys.argv[1:]
    chunk = 250
    if "--chunk" in args:
        i = args.index("--chunk")
        chunk = int(args[i + 1])
        del args[i:i + 2]
    out_dir, langs = args[0], args[1:]
    os.makedirs(out_dir, exist_ok=True)
    base = load("values")
    ja = load("values-ja")
    for lang in langs:
        have = load(lang) if os.path.isdir(os.path.join(RES, lang)) else {}
        items = []
        for (tag, name), (fname, e) in base.items():
            if (tag, name) in have:
                continue
            en = value_of(e)
            if skip(en):
                continue
            # 同じ名前の別の種類があるときは「名前#種類」にする（merge_translations.py が読み分ける）
            shared = any(n == name and t != tag for t, n in base)
            item = {"name": f"{name}#{tag}" if shared else name, "type": tag, "en": en}
            if (tag, name) in ja:
                item["ja"] = value_of(ja[(tag, name)][1])
            items.append(item)
        for n in range(0, len(items), chunk):
            path = os.path.join(out_dir, f"{lang}_{n // chunk + 1}.json")
            with open(path, "w", encoding="utf-8") as fp:
                json.dump(items[n:n + chunk], fp, ensure_ascii=False, indent=1)
        print(lang, len(items))


if __name__ == "__main__":
    main()
