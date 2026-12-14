"""Rust コアの画面の文言（tr!・msg!）を Android の文字列資源と Kotlin の対応表へ写す。

使い方: python3 -I devdevtools/i18n/sync_core_strings.py [--en <英語の JSON>] [--check]
  Rust のソース（rust/crates/*/src）から tr!("番号", "日本語", …) と msg!(…) を集めて:
  1. languages/src/main/res/values-ja/strings_core.xml を日本語で作り直す
  2. languages/src/main/res/values/strings_core.xml（英語）に無い番号を --en の JSON {"番号": "英語"} から足す。
     英語が無い番号があれば一覧を出して止まる（訳は先に英語を書いてから extract_missing.py → merge_translations.py）
  3. 使わなくなった番号を values*/strings_core.xml から消す
  4. core-rust/.../org/biwa/core/CoreMessages.kt（番号 → R.string の対応表）を作り直す
  --check: 書き込まず、ずれがあれば終了コード 1
資源の名前は core_<番号>。差し込みは Android と同じ %1$s（Rust の biwa-i18n が埋める）。
"""
import glob
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.normpath(os.path.join(os.path.dirname(__file__), "..", ".."))
RUST = os.path.join(ROOT, "rust", "crates")
RES = os.path.join(ROOT, "languages", "src", "main", "res")
KT = os.path.join(ROOT, "core-rust", "src", "main", "java", "org", "biwa", "core", "CoreMessages.kt")
FILE = "strings_core.xml"
CALL = re.compile(r'\b(?:tr|msg)!\(\s*"([a-z0-9_]+)"\s*,\s*"((?:[^"\\]|\\.)*)"', re.S)
PH = re.compile(r"%(?:\d+\$)?[sd]|%%")
BS = chr(92)
HEADER = """<?xml version="1.0" encoding="utf-8"?>
<!--
  ~ Copyright (C) 2026 Biwa Browser contributors
  ~
  ~ Licensed under the Apache License, Version 2.0 (the "License");
  ~ you may not use this file except in compliance with the License.
  ~ You may obtain a copy of the License at
  ~
  ~     http://www.apache.org/licenses/LICENSE-2.0
  ~
  ~ Unless required by applicable law or agreed to in writing, software
  ~ distributed under the License is distributed on an "AS IS" BASIS,
  ~ WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  ~ See the License for the specific language governing permissions and
  ~ limitations under the License.
  -->

<!-- Rust コア（biwa-i18n の tr!）の文言。devtools/i18n/sync_core_strings.py が番号をそろえる。 -->
<resources>
"""


def rust_unescape(s):
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c != BS:
            out.append(c)
            i += 1
            continue
        n = s[i + 1]
        if n == "\n":  # 行の続き: 次の行の頭の空白も飛ばす
            i += 2
            while i < len(s) and s[i] in " \t\r\n":
                i += 1
            continue
        out.append({"n": "\n", "t": "\t", "r": "\r", "0": "\0", BS: BS, '"': '"', "'": "'"}.get(n, n))
        i += 2
    return "".join(out)


def collect():
    keys = {}
    bad = []
    for f in sorted(glob.glob(os.path.join(RUST, "*", "src", "**", "*.rs"), recursive=True)):
        text = open(f, encoding="utf-8").read()
        # ファイルの中の試験（#[cfg(test)] mod tests { … }。ふつう末尾）は画面に出ないので数えない
        t = re.search(r"#\[cfg\(test\)\]\s*mod tests \{", text)
        if t:
            text = text[: t.start()]
        for m in CALL.finditer(text):
            key, ja = m.group(1), rust_unescape(m.group(2))
            if key in keys and keys[key] != ja:
                bad.append(f"{key}: 同じ番号で日本語が違う（{os.path.relpath(f, ROOT)}）")
            keys.setdefault(key, ja)
    return keys, bad


def esc(s):
    """Android の文字列資源の書き方にする（getString で元に戻る形）"""
    s = s.replace(BS, BS + BS)
    s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s = s.replace("'", BS + "'").replace('"', BS + '"')
    s = s.replace("\r\n", "\n").replace("\n", BS + "n").replace("\t", BS + "t")
    if s[:1] in ("@", "?"):
        s = BS + s
    return s


def load(folder):
    path = os.path.join(RES, folder, FILE)
    if not os.path.exists(path):
        return {}
    out = {}
    for e in ET.parse(path).getroot():
        if e.tag == "string":
            out[e.get("name")] = e.text or ""
    return out


def raw_entries(folder):
    """書いてあるそのままの形（逃がしたまま）で読む"""
    path = os.path.join(RES, folder, FILE)
    if not os.path.exists(path):
        return {}
    text = open(path, encoding="utf-8").read()
    return dict(re.findall(r'<string name="([^"]+)">(.*?)</string>', text, re.S))


def write(folder, entries, dry):
    body = "".join(f'    <string name="{n}">{v}</string>\n' for n, v in entries)
    data = HEADER + body + "</resources>\n"
    path = os.path.join(RES, folder, FILE)
    old = open(path, encoding="utf-8").read() if os.path.exists(path) else None
    if old == data:
        return False
    if not dry:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        open(path, "w", encoding="utf-8", newline="\n").write(data)
    return True


def kotlin(keys):
    lines = "\n".join(f'        "{k}" to R.string.core_{k},' for k in keys)
    return f"""/*
 * Copyright (C) 2026 Biwa Browser contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.biwa.core

import jp.hazuki.yuzubrowser.languages.R

/** devtools/i18n/sync_core_strings.py が作る（手で直さない）。Rust コアの文言の番号 → 文字列資源。 */
internal object CoreMessages {{
    val IDS: List<Pair<String, Int>> = listOf(
{lines}
    )
}}
"""


def main():
    args = sys.argv[1:]
    dry = "--check" in args
    en_add = {}
    if "--en" in args:
        with open(args[args.index("--en") + 1], encoding="utf-8") as fp:
            en_add = json.load(fp)
    keys, bad = collect()
    if bad:
        print("\n".join(bad))
        sys.exit(1)
    names = sorted(keys)
    changed = []

    # 日本語（Rust に書いてある文が正本）
    if write("values-ja", [(f"core_{k}", esc(keys[k])) for k in names], dry):
        changed.append("values-ja")

    # 英語
    en_raw = raw_entries("values")
    en_entries, missing, ph_bad = [], [], []
    for k in names:
        n = f"core_{k}"
        if k in en_add:
            v = en_add[k]
            if sorted(PH.findall(v)) != sorted(PH.findall(keys[k])):
                ph_bad.append(f"{k}: 差し込みが日本語と違う")
            en_entries.append((n, esc(v)))
        elif n in en_raw:
            en_entries.append((n, en_raw[n]))
        else:
            missing.append(k)
    if missing or ph_bad:
        print("英語が無い番号:" if missing else "")
        for k in missing:
            print(f"  {k}: {keys[k]}")
        print("\n".join(ph_bad))
        sys.exit(1)
    if write("values", en_entries, dry):
        changed.append("values")

    # ほかの言語: 使わなくなった番号を消す（訳は merge_translations.py が足す）
    wanted = {f"core_{k}" for k in names}
    for d in sorted(glob.glob(os.path.join(RES, "values-*", FILE))):
        folder = os.path.basename(os.path.dirname(d))
        if folder == "values-ja":
            continue
        raw = raw_entries(folder)
        kept = [(n, v) for n, v in raw.items() if n in wanted]
        if len(kept) != len(raw) and write(folder, kept, dry):
            changed.append(folder)

    kt = kotlin(names)
    old = open(KT, encoding="utf-8").read() if os.path.exists(KT) else None
    if old != kt:
        changed.append("CoreMessages.kt")
        if not dry:
            open(KT, "w", encoding="utf-8", newline="\n").write(kt)

    print(f"番号 {len(names)} 個。{'ずれ' if dry else '書き直し'}: {', '.join(changed) or 'なし'}")
    if dry and changed:
        sys.exit(1)


if __name__ == "__main__":
    main()
