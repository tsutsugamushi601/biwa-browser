"""アプリ内ヘルプの訳（languages/src/main/res/raw-xx/help_<ページ>.json）の足りない所を書き出し・取り込む。

正本は英語の languages/src/main/assets/help/locale/en/<ページ>.json（入れ子の {キー: 文字列}）。

使い方:
  python3 -I devtools/i18n/help_i18n.py extract <出力フォルダ> <raw-xx> [<raw-yy> ...]
      足りない項目を <出力フォルダ>/<raw-xx>.json に書く。中身は {"ページ": {"キー/キー": {"en": 英語, "ja": 日本語}}}
  python3 -I devtools/i18n/help_i18n.py merge <訳の JSON> [...] [--check]
      訳 {"ページ": {"キー/キー": 訳}} を確かめて raw-xx/help_<ページ>.json に足す（ファイル名 <raw-xx>.json から言語を決める）。
      確かめること: 英語にある項目か・空でないか・HTML のタグ（<a <br <code など）の数が英語と同じか。
"""
import json, os, re, sys
from collections import Counter

MAIN = os.path.join(os.path.dirname(__file__), "..", "..", "languages", "src", "main")
EN = os.path.join(MAIN, "assets", "help", "locale", "en")
RES = os.path.join(MAIN, "res")
TAG = re.compile(r"</?[a-zA-Z]+")


def flat(d, prefix=""):
    out = {}
    for k, v in d.items():
        key = f"{prefix}/{k}" if prefix else k
        if isinstance(v, dict):
            out.update(flat(v, key))
        else:
            out[key] = v
    return out


def load(path):
    if not os.path.exists(path):
        return {}
    with open(path, encoding="utf-8") as fp:
        return json.load(fp)


def pages():
    return sorted(f[:-5] for f in os.listdir(EN) if f.endswith(".json"))


def extract(out_dir, langs):
    os.makedirs(out_dir, exist_ok=True)
    for lang in langs:
        todo, n = {}, 0
        for page in pages():
            en = flat(load(os.path.join(EN, f"{page}.json")))
            ja = flat(load(os.path.join(RES, "raw-ja", f"help_{page}.json")))
            have = flat(load(os.path.join(RES, lang, f"help_{page}.json")))
            for k, v in en.items():
                if not isinstance(v, str) or (isinstance(have.get(k), str) and have[k].strip()):
                    continue
                item = {"en": v}
                if isinstance(ja.get(k), str):
                    item["ja"] = ja[k]
                todo.setdefault(page, {})[k] = item
                n += 1
        with open(os.path.join(out_dir, f"{lang}.json"), "w", encoding="utf-8") as fp:
            json.dump(todo, fp, ensure_ascii=False, indent=1)
        print(lang, n)


def put(tree, key, value):
    parts = key.split("/")
    for p in parts[:-1]:
        if not isinstance(tree.get(p), dict):
            tree[p] = {}
        tree = tree[p]
    tree[parts[-1]] = value


def merge(files, dry):
    bad_total = 0
    for path in files:
        lang = os.path.basename(path)[:-5]
        trs = load(path)
        added, bad = 0, []
        for page, items in trs.items():
            en = flat(load(os.path.join(EN, f"{page}.json")))
            target = os.path.join(RES, lang, f"help_{page}.json")
            tree = load(target)
            changed = False
            for k, tr in items.items():
                if k not in en:
                    bad.append((f"{page}:{k}", "英語にない項目"))
                    continue
                if not isinstance(tr, str) or not tr.strip():
                    bad.append((f"{page}:{k}", "空か文字列でない"))
                    continue
                if Counter(TAG.findall(en[k])) != Counter(TAG.findall(tr)):
                    bad.append((f"{page}:{k}", "HTML のタグが英語と違う"))
                    continue
                put(tree, k, tr)
                added += 1
                changed = True
            if changed and not dry:
                os.makedirs(os.path.dirname(target), exist_ok=True)
                with open(target, "w", encoding="utf-8", newline="\n") as fp:
                    json.dump(tree, fp, ensure_ascii=False, indent=2)
                    fp.write("\n")
        bad_total += len(bad)
        print(f"{lang}: 足す {added} / だめ {len(bad)}")
        for k, err in bad:
            print(f"  ✗ {k}: {err}")
    sys.exit(1 if bad_total else 0)


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "extract":
        extract(a[1], a[2:])
    else:
        merge([x for x in a[1:] if x != "--check"], "--check" in a)
