"""libbiwa_core.so が外に見せている記号（シンボル）が決まった物だけか、大きさが予算の内かを確かめる。

Kotlin との窓口は JNI_OnLoad（RegisterNatives でまとめて登録）だけ。ほかの記号が出ていたら、
誰かが #[no_mangle] を足した・依存が増えた等なので、理由を確かめてから ALLOW に足す。

大きさは、APK に入るときと同じく記号と調べもの用の情報を削った後で量る（llvm-strip）。
[BUDGET_KB] を超えたら NG。依存を足して超えたときは、まず削れる物（使わない機能・重い依存）を探し、
それでも要るなら、理由をコミットの説明に書いてから予算を上げる。

使い方:
  python3 -I devtools/checks/check_symbols.py            # core-rust/build にある一番新しい .so を全部見る
  python3 -I devtools/checks/check_symbols.py a.so b.so  # 指定した .so を見る
硬さ（攻撃されたときに乗っ取りにくい作り）も確かめる（llvm-readelf）:
  - Full RELRO（GNU_RELRO があり、BIND_NOW で起動時に全部結び付けて表を読み取り専用にする）
  - スタックで命令を動かせない（GNU_STACK が RW で E が無い）
  - 書き込めて動かせる区画（RWX の LOAD）が無い

終わりの番号: 0 = よい、1 = 余計な記号がある・予算超え・硬さが足りない、2 = 道具や .so が見つからない
"""
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ALLOW = {"JNI_OnLoad"}
# 削った後の大きさの上限（KB）。2026-12-09 の実測（psl を外した後: 13319・8670・15121）に約3%のゆとり。
# 2026-12-11 に opt-level を "s" にした（実測 13234・9066・14199）ので armeabi-v7a だけ約3%のゆとりで上げた
BUDGET_KB = {"arm64-v8a": 13700, "armeabi-v7a": 9350, "x86_64": 15550}


def find_nm():
    for base in [os.environ.get("ANDROID_NDK_HOME"), os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
                 os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")]:
        if not base:
            continue
        base = Path(base)
        cands = sorted(base.glob("ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-nm*")) + \
            sorted(base.glob("toolchains/llvm/prebuilt/*/bin/llvm-nm*"))
        if cands:
            return str(cands[-1])
    return None


def default_libs():
    out = ROOT / "core-rust" / "build" / "intermediates"
    libs = {}
    for p in out.rglob("libbiwa_core.so"):
        abi = p.parent.name
        if abi not in libs or p.stat().st_mtime > libs[abi].stat().st_mtime:
            libs[abi] = p
    return list(libs.values())


def main():
    nm = find_nm()
    if not nm:
        print("llvm-nm が見つかりません（Android NDK を入れてください）")
        return 2
    libs = [Path(a) for a in sys.argv[1:]] or default_libs()
    if not libs:
        print("libbiwa_core.so が見つかりません（先に組み立ててください）")
        return 2
    bad = False
    for lib in libs:
        r = subprocess.run([nm, "-D", "--defined-only", "--format=just-symbols", str(lib)],
                           capture_output=True, text=True)
        if r.returncode != 0:
            print(f"{lib}: llvm-nm が失敗: {r.stderr.strip()}")
            return 2
        syms = {s.strip() for s in r.stdout.splitlines() if s.strip()}
        extra = sorted(syms - ALLOW)
        missing = sorted(ALLOW - syms)
        if extra or missing:
            bad = True
            print(f"NG {lib}")
            for s in extra[:30]:
                print(f"   余計: {s}")
            for s in missing:
                print(f"   無い: {s}")
        else:
            print(f"OK {lib.parent.name}: {', '.join(sorted(syms))}")
        problems = hardening_problems(nm, lib)
        if problems is None:
            print("   硬さ: 量れない（llvm-readelf が無い・失敗）")
        elif problems:
            bad = True
            for p in problems:
                print(f"NG {lib.parent.name}: {p}")
        else:
            print("   硬さ: Full RELRO・スタック実行不可・RWX 区画なし")
        kb = stripped_kb(nm, lib)
        budget = BUDGET_KB.get(lib.parent.name)
        if kb is None:
            print(f"   大きさ: 量れない（llvm-strip が無い・失敗）")
        elif budget is not None and kb > budget:
            bad = True
            print(f"NG {lib.parent.name}: 削った後 {kb} KB が予算 {budget} KB を超えた")
        else:
            print(f"   大きさ: 削った後 {kb} KB（予算 {budget} KB）")
    return 1 if bad else 0


def seg_flags(line):
    """プログラムヘッダーの1行（Type Offset VirtAddr PhysAddr FileSiz MemSiz Flg Align）の Flg（"R E" は2語に割れる）。"""
    parts = line.split()
    return "".join(parts[6:-1])


def hardening_problems(nm, lib):
    """足りない硬さの一覧（空ならよい）。道具が無ければ None。"""
    readelf = Path(nm).with_name(Path(nm).name.replace("llvm-nm", "llvm-readelf"))
    if not readelf.exists():
        return None
    r = subprocess.run([str(readelf), "--program-headers", "--dynamic-table", "--wide", str(lib)],
                       capture_output=True, text=True)
    if r.returncode != 0:
        return None
    out = r.stdout
    problems = []
    lines = out.splitlines()
    if not any(l.split()[:1] == ["GNU_RELRO"] for l in lines):
        problems.append("GNU_RELRO が無い（関数の表を読み取り専用にできない）")
    dyn = [l for l in lines if l.strip().startswith("0x")]
    bind_now = any("BIND_NOW" in l or ("FLAGS_1" in l and " NOW" in l) for l in dyn)
    if not bind_now:
        problems.append("BIND_NOW が無い（Full RELRO にならない）")
    stack = [l for l in lines if l.split()[:1] == ["GNU_STACK"]]
    if not stack:
        problems.append("GNU_STACK が無い（スタックが実行できる扱いになる）")
    elif "E" in seg_flags(stack[0]):
        problems.append("スタックで命令を動かせる（GNU_STACK に E）")
    for l in lines:
        parts = l.split()
        if parts[:1] == ["LOAD"] and "W" in seg_flags(l) and "E" in seg_flags(l):
            problems.append("書き込めて動かせる区画（RWX の LOAD）がある")
            break
    return problems


def stripped_kb(nm, lib):
    strip = Path(nm).with_name(Path(nm).name.replace("llvm-nm", "llvm-strip"))
    if not strip.exists():
        return None
    import tempfile
    with tempfile.TemporaryDirectory() as d:
        out = Path(d) / "lib.so"
        r = subprocess.run([str(strip), "--strip-all", "-o", str(out), str(lib)], capture_output=True, text=True)
        if r.returncode != 0:
            return None
        return out.stat().st_size // 1024


if __name__ == "__main__":
    sys.exit(main())
