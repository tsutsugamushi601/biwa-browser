#!/usr/bin/env python3
# Copyright (C) 2026 Biwa Browser contributors. SPDX-License-Identifier: Apache-2.0
"""APK に入る Java・Kotlin の部品の一覧を、OSV-Scanner が読める gradle.lockfile の形にする。

`./gradlew :app:dependencies --configuration releaseRuntimeClasspath` の出力を読み、
実際に選ばれた版（`a -> b` なら b）だけを `group:name:version=releaseRuntimeClasspath` で書く。
組み立ての道具（Gradle のプラグインなど）は APK に入らないので含めない。

使い方:
    python3 -I devtools/checks/gradle_lockfile.py deps-release.txt > gradle.lockfile
"""
import re
import sys

CONFIG = "releaseRuntimeClasspath"
# 「+--- group:name:version」「\--- group:name:1.0 -> 2.0 (*)」「group:name -> 2.0」
# 「group:name:{prefer 2.1.0} -> 2.4.21」など。版の指定（{...}）は空白を含む
LINE = re.compile(r"[+\\]--- ([^\s:]+):([^\s:]+)(?::(\{[^}]*\}|[^\s]+))?(?: -> ([^\s]+))?")


def parse(lines):
    found = set()
    for line in lines:
        m = LINE.search(line)
        if not m:
            continue
        group, name, version, resolved = m.groups()
        version = resolved or version
        if not version or version.startswith("{") or group == "project":
            continue
        found.add(f"{group}:{name}:{version}")
    return sorted(found)


def main(argv):
    if len(argv) != 2:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    with open(argv[1], encoding="utf-8") as f:
        deps = parse(f)
    if not deps:
        print("部品が1つも見つからない（Gradle の出力を確かめる）", file=sys.stderr)
        return 1
    print("# releaseRuntimeClasspath（APK に入る部品）。devtools/checks/gradle_lockfile.py が作る")
    for d in deps:
        print(f"{d}={CONFIG}")
    print("empty=")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
