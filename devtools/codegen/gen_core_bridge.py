"""BiwaRustCore の手書き JNI の「決まった形の部分」を作る。

元は Rust の型と関数（corespec.py が読む）。作る物:
  1. schema/biwa.fbs の「core」区画（受け渡しの型の FlatBuffers の形）
  2. src/bridge/core_gen.rs（型の変換・JNI の関数・登録表）
  3. core-rust/.../org/biwa/core/ffi/CoreGen.kt（Kotlin の型・変換・BiwaRustCore）

流し方: python3 -I devtools/codegen/gen_core_bridge.py
その後 tools/gen_flatbuffers.ps1 で flatc を流す（Rust と Java の FlatBuffers のコード）。
lib.rs の関数を足す・型を変えたら、両方を流し直す。
"""
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import corespec  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
CRATE = REPO / "rust" / "crates" / "biwa-ffi"
FBS = CRATE / "schema" / "biwa.fbs"
RS_OUT = CRATE / "src" / "bridge" / "core_gen.rs"
KT_OUT = REPO / "core-rust" / "src" / "main" / "java" / "org" / "biwa" / "core" / "ffi" / "CoreGen.kt"

BEGIN = "// ---- core: devtools/codegen/gen_core_bridge.py が作る（ここから下は手で直さない）----"

RECS = corespec.records()
ENUMS = corespec.SIMPLE_ENUMS
SCALARS = {
    # Rust: (fb, Kotlin, Java の取り出し→Kotlin, Kotlin→Java の入れ, 既定)
    "bool": ("bool", "Boolean", "{}", "{}"),
    "u16": ("ushort", "UShort", "{}.toUShort()", "{}.toInt()"),
    "u32": ("uint", "UInt", "{}.toUInt()", "{}.toLong()"),
    "u64": ("ulong", "ULong", "{}.toULong()", "{}.toLong()"),
    "i64": ("long", "Long", "{}", "{}"),
    "f32": ("float", "Float", "{}", "{}"),
    "f64": ("double", "Double", "{}", "{}"),
}

HEADER_RS = "// Copyright (C) 2026 Biwa Browser contributors\n// SPDX-License-Identifier: Apache-2.0\n"
HEADER_KT = """/*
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
"""


# ---------------------------------------------------------------- 型

def parse(t):
    t = t.replace("std::collections::", "").replace("ai::", "").replace("crate::", "")
    if t.startswith("Result<"):
        return ("result", parse(corespec.split_top(t[7:-1])[0]))
    if t.startswith("Option<"):
        return ("opt", parse(t[7:-1]))
    if t == "Vec<u8>":
        return ("bytes",)
    if t.startswith("Vec<"):
        return ("list", parse(t[4:-1]))
    if t.startswith("HashMap<"):
        return ("map",)
    if t in SCALARS:
        return ("scalar", t)
    if t == "String":
        return ("str",)
    if t == "()":
        return ("unit",)
    if t in RECS:
        return ("rec", t)
    if t in ENUMS:
        return ("enum", t)
    if t.startswith("Box<dyn"):
        return ("sink", t[7:-1])
    raise SystemExit(f"unknown type: {t}")


def camel(s):
    parts = s.split("_")
    return parts[0] + "".join(p[:1].upper() + p[1:] for p in parts[1:])


def pascal(s):
    c = camel(s)
    return c[:1].upper() + c[1:]


def rs_path(name):
    f = RECS[name][0] if name in RECS else ENUMS[name][0]
    mod = {"lib.rs": ""}.get(f, f[:-3] + "::")
    return f"crate::{mod}{name}"


def kt_type(ty):
    k = ty[0]
    if k == "str":
        return "String"
    if k == "scalar":
        return SCALARS[ty[1]][1]
    if k == "opt":
        return kt_type(ty[1]) + "?"
    if k == "bytes":
        return "ByteArray"
    if k == "list":
        return f"List<{kt_type(ty[1])}>"
    if k == "map":
        return "Map<String, String>"
    if k in ("rec", "enum"):
        return ty[1]
    if k == "sink":
        return ty[1]
    if k == "unit":
        return "Unit"
    raise SystemExit(f"kt_type {ty}")


# 返す型で「XxxList」の表が要る物
LIST_TABLES = set()


# ---------------------------------------------------------------- FlatBuffers の形

def fbs_field(n, ty):
    k = ty[0]
    if k == "str":
        return [f"  {n}:string;"]
    if k == "scalar":
        return [f"  {n}:{SCALARS[ty[1]][0]};"]
    if k == "bytes":
        return [f"  {n}:[ubyte];"]
    if k == "map":
        return [f"  {n}:[TextPair];"]
    if k == "rec":
        return [f"  {n}:{ty[1]};"]
    if k == "list":
        inner = ty[1]
        if inner[0] == "str":
            return [f"  {n}:[string];"]
        if inner[0] == "rec":
            return [f"  {n}:[{inner[1]}];"]
        if inner == ("list", ("str",)):
            return [f"  {n}:[StringList];"]
        if inner == ("scalar", "f32"):
            return [f"  {n}:[float];"]
    if k == "opt":
        inner = ty[1]
        if inner[0] == "scalar":
            return [f"  {n}:{SCALARS[inner[1]][0]};", f"  has_{n}:bool;"]
        return fbs_field(n, inner)
    raise SystemExit(f"fbs_field {n} {ty}")


def gen_fbs(methods):
    out = [BEGIN, "",
           "/// 名前と値の組（文字→文字の対応表の1件）。", "table TextPair {", "  name:string;", "  value:string;", "}", "",
           "table TextMap {", "  items:[TextPair];", "}", "",
           "/// 文字の表（一覧の一覧）。", "table StringGrid {", "  rows:[StringList];", "}", "",
           "table FloatList {", "  items:[float];", "}", "",
           "/// エージェントの操作の危険度（kind: 0 安全・1 人の確認が要る・2 決まりで止めた）。",
           "table AgentActionRisk {", "  kind:byte;", "  reason:string;", "  target_origin:string;", "}", ""]
    for name, (_, fields) in RECS.items():
        out.append(f"table {name} {{")
        for n, t in fields:
            out += fbs_field(n, parse(t))
        out += ["}", ""]
    for m in methods:
        r = parse(m["ret"])
        if r[0] == "result":
            r = r[1]
        if r[0] == "list" and r[1][0] == "rec":
            LIST_TABLES.add(r[1][1])
    for name in sorted(LIST_TABLES):
        out += [f"table {name}List {{", f"  items:[{name}];", "}", ""]
    s = FBS.read_text(encoding="utf-8")
    if BEGIN in s:
        s = s[: s.index(BEGIN)]
    s = s.rstrip() + "\n\n" + "\n".join(out).rstrip() + "\n"
    FBS.write_text(s, encoding="utf-8", newline="\n")


# ---------------------------------------------------------------- Rust

def rs_enc_field(n, ty):
    """(前に置く文, Args の欄)"""
    k = ty[0]
    v = f"v.{n}"
    if k == "str":
        return [f"let f_{n} = b.create_string(&{v});"], [f"{n}: Some(f_{n})"]
    if k == "scalar":
        return [], [f"{n}: {v}"]
    if k == "bytes":
        return [f"let f_{n} = b.create_vector(&{v}[..]);"], [f"{n}: Some(f_{n})"]
    if k == "map":
        return [f"let f_{n} = enc_pairs(b, &{v});"], [f"{n}: Some(f_{n})"]
    if k == "rec":
        return [f"let f_{n} = enc_{ty[1]}(b, &{v});"], [f"{n}: Some(f_{n})"]
    if k == "list":
        inner = ty[1]
        if inner[0] == "str":
            return [f"let f_{n} = enc_strs(b, &{v});"], [f"{n}: Some(f_{n})"]
        if inner[0] == "rec":
            return [f"let f_{n} = {{ let o: Vec<_> = {v}.iter().map(|x| enc_{inner[1]}(b, x)).collect(); b.create_vector(&o) }};"], [f"{n}: Some(f_{n})"]
        if inner == ("list", ("str",)):
            return [f"let f_{n} = enc_grid_rows(b, &{v});"], [f"{n}: Some(f_{n})"]
    if k == "opt":
        inner = ty[1]
        if inner[0] == "scalar":
            return [], [f"{n}: {v}.unwrap_or_default()", f"has_{n}: {v}.is_some()"]
        if inner[0] == "str":
            return [f"let f_{n} = {v}.as_deref().map(|s| b.create_string(s));"], [f"{n}: f_{n}"]
        if inner[0] == "bytes":
            return [f"let f_{n} = {v}.as_deref().map(|x| b.create_vector(x));"], [f"{n}: f_{n}"]
        if inner[0] == "rec":
            return [f"let f_{n} = {v}.as_ref().map(|x| enc_{inner[1]}(b, x));"], [f"{n}: f_{n}"]
    raise SystemExit(f"rs_enc_field {n} {ty}")


def rs_dec_field(rec, n, ty):
    k = ty[0]
    a = f"t.{n}()"
    if k == "str":
        return f"{a}.unwrap_or_default().to_owned()"
    if k == "scalar":
        return a
    if k == "bytes":
        return f"{a}.map(|x| x.bytes().to_vec()).unwrap_or_default()"
    if k == "map":
        return f"{a}.map(dec_pairs).unwrap_or_default()"
    if k == "rec":
        return f"dec_{ty[1]}({a}.ok_or_else(|| missing(\"{rec}.{n}\"))?)?"
    if k == "list":
        inner = ty[1]
        if inner[0] == "str":
            return f"{a}.map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default()"
        if inner[0] == "rec":
            return f"{a}.map(|x| x.iter().map(dec_{inner[1]}).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default()"
        if inner == ("list", ("str",)):
            return f"{a}.map(dec_grid_rows).unwrap_or_default()"
    if k == "opt":
        inner = ty[1]
        if inner[0] == "scalar":
            return f"if t.has_{n}() {{ Some({a}) }} else {{ None }}"
        if inner[0] == "str":
            return f"{a}.map(str::to_owned)"
        if inner[0] == "bytes":
            return f"{a}.map(|x| x.bytes().to_vec())"
        if inner[0] == "rec":
            return f"{a}.map(dec_{inner[1]}).transpose()?"
    raise SystemExit(f"rs_dec_field {n} {ty}")


def rs_jni_param(n, ty):
    """(JNI マクロの型, Rust の引数の型, 取り出す文)"""
    k = ty[0]
    if k == "str":
        return "JString", "JString<'local>", f"let {n} = string(env, &{n})?;"
    if k == "opt" and ty[1][0] == "str":
        return "JString", "JString<'local>", f"let {n} = opt_string(env, &{n})?;"
    if k == "scalar":
        s = ty[1]
        if s == "bool":
            return "jboolean", "jboolean", ""
        if s == "u32":
            return "jint", "jint", f"let {n} = {n} as u32;"
        if s == "u64":
            return "jlong", "jlong", f"let {n} = {n} as u64;"
        if s == "f32":
            return "jfloat", "jfloat", ""
    if k == "enum":
        return "jint", "jint", f"let {n} = dec_{ty[1]}({n})?;"
    if k == "sink":
        return "JObject", "JObject<'local>", f"let {n}: Box<dyn crate::{ty[1]}> = Box::new(JavaSink::new(env, &{n})?);"
    if k == "list" and ty[1][0] == "str":
        return "jbyte[]", "JByteArray<'local>", f"let {n} = read_string_list(&bytes(env, &{n})?)?;"
    if k == "list" and ty[1] == ("list", ("str",)):
        return "jbyte[]", "JByteArray<'local>", f"let {n} = dec_grid(&bytes(env, &{n})?)?;"
    if k == "map":
        return "jbyte[]", "JByteArray<'local>", f"let {n} = dec_map(&bytes(env, &{n})?)?;"
    if k == "rec":
        return "jbyte[]", "JByteArray<'local>", f"let {n} = dec_{ty[1]}(root::<fb::{ty[1]}>(&bytes(env, &{n})?)?)?;"
    if k == "opt" and ty[1][0] == "rec":
        r = ty[1][1]
        return "jbyte[]", "JByteArray<'local>", f"let {n} = if {n}.is_null() {{ None }} else {{ Some(dec_{r}(root::<fb::{r}>(&bytes(env, &{n})?)?)?) }};"
    if k == "opt" and ty[1] == ("list", ("scalar", "f32")):
        return "jbyte[]", "JByteArray<'local>", f"let {n} = if {n}.is_null() {{ None }} else {{ Some(dec_floats(&bytes(env, &{n})?)?) }};"
    raise SystemExit(f"rs_jni_param {n} {ty}")


def rs_ret(ty):
    """(JNI マクロの戻りの型, Rust の戻りの型, 返す式)"""
    k = ty[0]
    if k == "unit":
        return None, "()", "Ok(())"
    if k == "scalar" and ty[1] == "bool":
        return "jboolean", "jboolean", "Ok(r)"
    if k == "scalar" and ty[1] == "u32":
        return "jint", "jint", "Ok(r as jint)"
    if k == "str":
        return "JString", "JString<'local>", "Ok(env.new_string(r)?)"
    if k == "opt" and ty[1][0] == "str":
        return "JString", "JString<'local>", "new_opt_string(env, r.as_deref())"
    if k == "rec":
        return "jbyte[]", "JByteArray<'local>", f"{{ let mut b = FlatBufferBuilder::new(); let o = enc_{ty[1]}(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }}"
    if k == "opt" and ty[1][0] == "rec":
        n = ty[1][1]
        return "jbyte[]", "JByteArray<'local>", f"match r {{ Some(r) => {{ let mut b = FlatBufferBuilder::new(); let o = enc_{n}(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }} None => Ok(JByteArray::default()) }}"
    if k == "list" and ty[1][0] == "str":
        return "jbyte[]", "JByteArray<'local>", "new_bytes(env, &string_list(&r))"
    if k == "list" and ty[1] == ("list", ("str",)):
        return "jbyte[]", "JByteArray<'local>", "new_bytes(env, &enc_grid(&r))"
    if k == "list" and ty[1][0] == "rec":
        n = ty[1][1]
        return "jbyte[]", "JByteArray<'local>", (
            f"{{ let mut b = FlatBufferBuilder::new(); let o: Vec<_> = r.iter().map(|x| enc_{n}(&mut b, x)).collect(); "
            f"let items = b.create_vector(&o); let root = fb::{n}List::create(&mut b, &fb::{n}ListArgs {{ items: Some(items) }}); "
            f"b.finish(root, None); new_bytes(env, b.finished_data()) }}")
    raise SystemExit(f"rs_ret {ty}")


def gen_rs(methods):
    o = [HEADER_RS, "",
         "//! devtools/codegen/gen_core_bridge.py が作る（手で直さない）。BiwaRustCore の JNI の関数と、受け渡しの型の FlatBuffers 変換。",
         "//! 手書きの部分（呼び出しの取り消し・コールバック・作る/捨てる）は core.rs。",
         "",
         "use flatbuffers::{FlatBufferBuilder, WIPOffset};",
         "use jni::objects::{JByteArray, JClass, JObject, JString};",
         "use jni::sys::{jboolean, jfloat, jint, jlong};",
         "use jni::{Env, NativeMethod};",
         "",
         "@@CORE_RT_USE@@",
         "use super::fail::{Fail, Res, ThrowCore};",
         "use super::fb;",
         "use super::handle::borrow;",
         "use super::text::{bytes, new_bytes, new_opt_string, opt_string, read_string_list, string, string_list};",
         "use crate::BiwaRustCore;",
         "",
         "macro_rules! core_method {",
         "    ($($tt:tt)*) => {",
         "        ::jni::native_method! { error_policy = ThrowCore, $($tt)* }",
         "    };",
         "}",
         "",
         "// ---- 共通の小さな変換 ----",
         "",
         "pub(super) fn enc_strs<'b>(b: &mut FlatBufferBuilder<'b>, v: &[String]) -> WIPOffset<flatbuffers::Vector<'b, flatbuffers::ForwardsUOffset<&'b str>>> {",
         "    let o: Vec<_> = v.iter().map(|s| b.create_string(s)).collect();",
         "    b.create_vector(&o)",
         "}",
         "",
         "pub(super) fn enc_grid_rows<'b>(b: &mut FlatBufferBuilder<'b>, v: &[Vec<String>]) -> WIPOffset<flatbuffers::Vector<'b, flatbuffers::ForwardsUOffset<fb::StringList<'b>>>> {",
         "    let o: Vec<_> = v.iter().map(|row| { let items = enc_strs(b, row); fb::StringList::create(b, &fb::StringListArgs { items: Some(items) }) }).collect();",
         "    b.create_vector(&o)",
         "}",
         "",
         "pub(super) fn dec_grid_rows<'a>(v: flatbuffers::Vector<'a, flatbuffers::ForwardsUOffset<fb::StringList<'a>>>) -> Vec<Vec<String>> {",
         "    v.iter().map(|r| r.items().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default()).collect()",
         "}",
         "",
         "pub(super) fn enc_pairs<'b, 'm>(b: &mut FlatBufferBuilder<'b>, m: impl IntoIterator<Item = (&'m String, &'m String)>) -> WIPOffset<flatbuffers::Vector<'b, flatbuffers::ForwardsUOffset<fb::TextPair<'b>>>> {",
         "    let o: Vec<_> = m.into_iter().map(|(k, v)| { let name = b.create_string(k); let value = b.create_string(v); fb::TextPair::create(b, &fb::TextPairArgs { name: Some(name), value: Some(value) }) }).collect();",
         "    b.create_vector(&o)",
         "}",
         "",
         "pub(super) fn dec_pairs<'a, C: FromIterator<(String, String)>>(v: flatbuffers::Vector<'a, flatbuffers::ForwardsUOffset<fb::TextPair<'a>>>) -> C {",
         "    v.iter().map(|p| (p.name().unwrap_or_default().to_owned(), p.value().unwrap_or_default().to_owned())).collect()",
         "}",
         ""]
    # 列挙
    for name, (_, variants) in ENUMS.items():
        o.append(f"pub(super) fn dec_{name}(n: jint) -> Res<{rs_path(name)}> {{")
        o.append("    Ok(match n {")
        for i, v in enumerate(variants):
            o.append(f"        {i} => {rs_path(name)}::{v},")
        o.append(f"        _ => return Err(Fail::State(format!(\"bad {name}: {{n}}\"))),")
        o += ["    })", "}", ""]
    # 型
    o += ["// ---- 受け渡しの型 ----", ""]
    for name, (_, fields) in RECS.items():
        pre, args = [], []
        for n, t in fields:
            p, a = rs_enc_field(n, parse(t))
            pre += p
            args += a
        o.append(f"pub(super) fn enc_{name}<'b>(b: &mut FlatBufferBuilder<'b>, v: &{rs_path(name)}) -> WIPOffset<fb::{name}<'b>> {{")
        o += ["    " + x for x in pre]
        o.append(f"    fb::{name}::create(b, &fb::{name}Args {{")
        o += ["        " + x + "," for x in args]
        o += ["    })", "}", ""]
        o.append(f"pub(super) fn dec_{name}(t: fb::{name}<'_>) -> Res<{rs_path(name)}> {{")
        o.append(f"    Ok({rs_path(name)} {{")
        for n, t in fields:
            o.append(f"        {n}: {rs_dec_field(name, n, parse(t))},")
        o += ["    })", "}", ""]
    # 関数
    o += ["// ---- BiwaRustCore の関数（Kotlin の org.biwa.core.ffi.CoreNative） ----", ""]
    table = []
    for m in methods:
        name = m["name"]
        jparams = ["owner: JObject", "handle: jlong"]
        rparams = ["_owner: JObject<'local>", "handle: jlong"]
        if m["async"]:
            jparams.append("call_id: jlong")
            rparams.append("call_id: jlong")
        stmts = []
        args = []
        for n, t in m["params"]:
            ty = parse(t)
            jt, rt, st = rs_jni_param(n, ty)
            jparams.append(f"{n}: {jt}")
            rparams.append(f"{n}: {rt}")
            if st:
                stmts.append(st)
            args.append(n)
        ret = parse(m["ret"])
        is_result = ret[0] == "result"
        inner = ret[1] if is_result else ret
        jret, rret, expr = rs_ret(inner)
        sig = f"static fn {name}({', '.join(jparams)})" + (f" -> {jret}" if jret else "")
        table.append(f"    core_method! {{ {sig} }},")
        o.append(f"fn {name}<'local>(env: &mut Env<'local>, _c: JClass<'local>, {', '.join(rparams)}) -> Res<{rret}> {{")
        o.append("    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。")
        o.append("    let core = unsafe { borrow::<BiwaRustCore>(handle)? };")
        o += ["    " + s for s in stmts]
        call = f"core.{name}({', '.join(args)})"
        if m["async"]:
            if is_result:
                o.append(f"    let r = run_call(call_id, {call})?;")
            else:
                o.append(f"    let r = run_call(call_id, async {{ Ok({call}.await) }})?;")
        else:
            o.append(f"    let r = {call}{'?' if is_result else ''};")
        if inner[0] == "unit":
            o.append("    let () = r;")
        o.append(f"    {expr}")
        o += ["}", ""]
    o.append("pub(super) const METHODS: &[NativeMethod] = &[")
    o += table
    o.append("    core_method! { static fn create(data_dir: JString, cache_dir: JString) -> jlong },")
    o.append("    core_method! { static fn free(handle: jlong) },")
    o.append("    core_method! { static fn cancel_call(call_id: jlong) },")
    o.append("];")
    o.append("")
    o.append("use super::core_rt::{cancel_call, create, free};")
    text = "\n".join(o) + "\n"
    # 使う物だけ取り込む（一覧・表の受け渡しが無くなったときに「使っていない」の警告を出さない）
    names = ["JavaSink", "dec_floats", "dec_grid", "dec_map", "enc_grid", "missing", "root", "run_call"]
    body = text.replace("@@CORE_RT_USE@@", "")
    used = [n for n in names if re.search(r"\b" + n + r"\b", body)]
    text = text.replace("@@CORE_RT_USE@@", "use super::core_rt::{" + ", ".join(used) + "};")
    RS_OUT.write_text(text, encoding="utf-8", newline="\n")


# ---------------------------------------------------------------- Kotlin

def fbq(name):
    return f"org.biwa.core.fb.{name}"


def kt_enc_field(rec, n, ty):
    """(前に置く文, add の文)"""
    k = ty[0]
    c = camel(n)
    P = pascal(n)
    T = fbq(rec)
    v = f"v.{c}"
    if k == "str":
        return [f"val o{P} = b.createString({v})"], [f"{T}.add{P}(b, o{P})"]
    if k == "scalar":
        return [], [f"{T}.add{P}(b, {SCALARS[ty[1]][3].format(v)})"]
    if k == "bytes":
        return [f"val o{P} = {T}.create{P}Vector(b, {v})"], [f"{T}.add{P}(b, o{P})"]
    if k == "map":
        return [f"val o{P} = {T}.create{P}Vector(b, encPairs(b, {v}))"], [f"{T}.add{P}(b, o{P})"]
    if k == "rec":
        return [f"val o{P} = enc{ty[1]}(b, {v})"], [f"{T}.add{P}(b, o{P})"]
    if k == "list":
        inner = ty[1]
        if inner[0] == "str":
            return [f"val o{P} = {T}.create{P}Vector(b, IntArray({v}.size) {{ b.createString({v}[it]) }})"], [f"{T}.add{P}(b, o{P})"]
        if inner[0] == "rec":
            return [f"val o{P} = {T}.create{P}Vector(b, IntArray({v}.size) {{ enc{inner[1]}(b, {v}[it]) }})"], [f"{T}.add{P}(b, o{P})"]
        if inner == ("list", ("str",)):
            return [f"val o{P} = {T}.create{P}Vector(b, IntArray({v}.size) {{ encStringListTable(b, {v}[it]) }})"], [f"{T}.add{P}(b, o{P})"]
    if k == "opt":
        inner = ty[1]
        if inner[0] == "scalar":
            return [], [f"{v}?.let {{ {T}.add{P}(b, {SCALARS[inner[1]][3].format('it')}); {T}.addHas{P}(b, true) }}"]
        if inner[0] == "str":
            return [f"val o{P} = {v}?.let {{ b.createString(it) }} ?: 0"], [f"if (o{P} != 0) {T}.add{P}(b, o{P})"]
        if inner[0] == "bytes":
            return [f"val o{P} = {v}?.let {{ {T}.create{P}Vector(b, it) }} ?: 0"], [f"if (o{P} != 0) {T}.add{P}(b, o{P})"]
        if inner[0] == "rec":
            return [f"val o{P} = {v}?.let {{ enc{inner[1]}(b, it) }} ?: 0"], [f"if (o{P} != 0) {T}.add{P}(b, o{P})"]
    raise SystemExit(f"kt_enc_field {n} {ty}")


def kt_dec_field(rec, n, ty):
    k = ty[0]
    c = camel(n)
    a = f"t.{c}()"
    if k == "str":
        return f"{a} ?: \"\""
    if k == "scalar":
        return SCALARS[ty[1]][2].format(a)
    if k == "bytes":
        return f"bytesOf(t.{c}AsByteBuffer()) ?: ByteArray(0)"
    if k == "map":
        return f"(0 until t.{c}Length()).associate {{ t.{c}(it).let {{ p -> (p.name() ?: \"\") to (p.value() ?: \"\") }} }}"
    if k == "rec":
        return f"dec{ty[1]}(requireNotNull({a}) {{ \"{rec}.{n}\" }})"
    if k == "list":
        inner = ty[1]
        if inner[0] == "str":
            return f"List(t.{c}Length()) {{ t.{c}(it) ?: \"\" }}"
        if inner[0] == "rec":
            return f"List(t.{c}Length()) {{ dec{inner[1]}(t.{c}(it)) }}"
        if inner == ("list", ("str",)):
            return f"List(t.{c}Length()) {{ decStringListTable(t.{c}(it)) }}"
    if k == "opt":
        inner = ty[1]
        if inner[0] == "scalar":
            return f"if (t.has{pascal(n)}()) {SCALARS[inner[1]][2].format(a)} else null"
        if inner[0] == "str":
            return a
        if inner[0] == "bytes":
            return f"bytesOf(t.{c}AsByteBuffer())"
        if inner[0] == "rec":
            return f"{a}?.let(::dec{inner[1]})"
    raise SystemExit(f"kt_dec_field {n} {ty}")


def kt_arg(n, ty):
    """(external の型, 渡す式)"""
    k = ty[0]
    c = camel(n)
    if k == "str":
        return "String", c
    if k == "opt" and ty[1][0] == "str":
        return "String?", c
    if k == "scalar":
        s = ty[1]
        return {"bool": ("Boolean", c), "u32": ("Int", f"{c}.toInt()"), "u64": ("Long", f"{c}.toLong()"),
                "f32": ("Float", c)}[s]
    if k == "enum":
        return "Int", f"{c}.ordinal"
    if k == "sink":
        # Rust 側は java.lang.Object で登録する（JNI の型を1つにする）
        return "Any", c
    if k == "list" and ty[1][0] == "str":
        return "ByteArray", f"encStringList({c})"
    if k == "list" and ty[1] == ("list", ("str",)):
        return "ByteArray", f"encStringGrid({c})"
    if k == "map":
        return "ByteArray", f"encTextMap({c})"
    if k == "rec":
        return "ByteArray", f"encRoot{ty[1]}({c})"
    if k == "opt" and ty[1][0] == "rec":
        return "ByteArray?", f"{c}?.let(::encRoot{ty[1][1]})"
    if k == "opt" and ty[1] == ("list", ("scalar", "f32")):
        return "ByteArray?", f"{c}?.let(::encFloatList)"
    raise SystemExit(f"kt_arg {n} {ty}")


def kt_ret(ty):
    """(external の戻り, 受け取りの式（{} に呼び出し）)"""
    k = ty[0]
    if k == "unit":
        return "Unit", "{}"
    if k == "scalar" and ty[1] == "bool":
        return "Boolean", "{}"
    if k == "scalar" and ty[1] == "u32":
        return "Int", "{}.toUInt()"
    if k == "str":
        return "String", "{}"
    if k == "opt" and ty[1][0] == "str":
        return "String?", "{}"
    if k == "rec":
        return "ByteArray", f"decRoot{ty[1]}({{}})"
    if k == "opt" and ty[1][0] == "rec":
        return "ByteArray?", f"{{}}?.let(::decRoot{ty[1][1]})"
    if k == "list" and ty[1][0] == "str":
        return "ByteArray", "decStringList({})"
    if k == "list" and ty[1] == ("list", ("str",)):
        return "ByteArray", "decStringGrid({})"
    if k == "list" and ty[1][0] == "rec":
        return "ByteArray", f"decList{ty[1][1]}({{}})"
    raise SystemExit(f"kt_ret {ty}")


def gen_kt(methods):
    o = [HEADER_KT,
         "// devtools/codegen/gen_core_bridge.py が作る（手で直さない）。Rust の BiwaRustCore を呼ぶ Kotlin の入口と、受け渡しの型。",
         "// 手書きの部分（呼び出しの取り消し・コールバック）は CoreRuntime.kt。",
         "@file:Suppress(\"unused\", \"RedundantVisibilityModifier\")",
         "",
         "package org.biwa.core.ffi",
         "",
         "import com.google.flatbuffers.FlatBufferBuilder",
         "import org.biwa.core.NativeCleaner",
         "import java.nio.ByteBuffer",
         ""]
    # 列挙
    for name, (_, variants) in ENUMS.items():
        o.append(f"enum class {name} {{")
        o += [f"    {re.sub(r'(?<!^)(?=[A-Z])', '_', v).upper()}," for v in variants]
        o += ["}", ""]
    # 型
    for name, (_, fields) in RECS.items():
        o.append(f"data class {name}(")
        for n, t in fields:
            d = corespec.DEFAULTS.get((name, n))
            o.append(f"    var {camel(n)}: {kt_type(parse(t))}" + (f" = {d}" if d else "") + ",")
        o += [")", ""]
    # 変換
    o += ["// ---- FlatBuffers との変換 ----", ""]
    for name, (_, fields) in RECS.items():
        pre, adds = [], []
        for n, t in fields:
            p, a = kt_enc_field(name, n, parse(t))
            pre += p
            adds += a
        o.append(f"internal fun enc{name}(b: FlatBufferBuilder, v: {name}): Int {{")
        o += ["    " + x for x in pre]
        o.append(f"    {fbq(name)}.start{name}(b)")
        o += ["    " + x for x in adds]
        o.append(f"    return {fbq(name)}.end{name}(b)")
        o += ["}", ""]
        o.append(f"internal fun dec{name}(t: {fbq(name)}): {name} = {name}(")
        for n, t in fields:
            o.append(f"    {camel(n)} = {kt_dec_field(name, n, parse(t))},")
        o += [")", ""]
        o.append(f"internal fun encRoot{name}(v: {name}): ByteArray = finish {{ enc{name}(it, v) }}")
        o.append(f"internal fun decRoot{name}(data: ByteArray): {name} = dec{name}({fbq(name)}.getRootAs{name}(ByteBuffer.wrap(data)))")
        o.append("")
    for name in sorted(LIST_TABLES):
        o.append(f"internal fun decList{name}(data: ByteArray): List<{name}> {{")
        o.append(f"    val t = {fbq(name + 'List')}.getRootAs{name}List(ByteBuffer.wrap(data))")
        o.append(f"    return List(t.itemsLength()) {{ dec{name}(t.items(it)) }}")
        o += ["}", ""]
    # external
    o += ["/** Rust の関数（JNI_OnLoad で登録）。直接は使わず BiwaRustCore を通す。 */",
          "internal object CoreNative {",
          "    init {",
          "        // 読み込むと JNI_OnLoad がこのクラスの external fun をまとめて登録する",
          "        System.loadLibrary(\"biwa_core\")",
          "    }",
          "",
          "    @JvmStatic external fun create(dataDir: String, cacheDir: String): Long",
          "    @JvmStatic external fun free(handle: Long)",
          "    @JvmStatic external fun cancelCall(callId: Long)"]
    for m in methods:
        ps = ["owner: Any", "handle: Long"] + (["callId: Long"] if m["async"] else [])
        for n, t in m["params"]:
            ps.append(f"{camel(n)}: {kt_arg(n, parse(t))[0]}")
        r = parse(m["ret"])
        r = r[1] if r[0] == "result" else r
        jr = kt_ret(r)[0]
        o.append(f"    @JvmStatic external fun {camel(m['name'])}({', '.join(ps)})" + ("" if jr == "Unit" else f": {jr}"))
    o += ["}", ""]
    # BiwaRustCore
    o += ["/**",
          " * Rust コア（UniFFI の時と同じ名前・同じ形）。重い処理と通信は suspend fun（裏のスレッドで動き、取り消せる）。",
          " * 失敗は org.biwa.core.CoreException（UserFacing / Cancelled）。",
          " */",
          "class BiwaRustCore private constructor(private val handle: Long) {",
          "    constructor(dataDir: String, cacheDir: String) : this(CoreNative.create(dataDir, cacheDir))",
          "",
          "    init {",
          "        NativeCleaner.register(this, handle, CoreNative::free)",
          "    }",
          ""]
    for m in methods:
        kname = camel(m["name"])
        ps, args = [], ["this", "handle"] + (["id"] if m["async"] else [])
        for n, t in m["params"]:
            ty = parse(t)
            ps.append(f"{camel(n)}: {kt_type(ty)}")
            args.append(kt_arg(n, ty)[1])
        r = parse(m["ret"])
        r = r[1] if r[0] == "result" else r
        jr, conv = kt_ret(r)
        rt = "" if r[0] == "unit" else f": {kt_type(r)}"
        call = conv.format(f"CoreNative.{kname}({', '.join(args)})")
        if m["async"]:
            o.append(f"    suspend fun {kname}({', '.join(ps)}){rt} = coreCall {{ id -> {call} }}")
        else:
            o.append(f"    fun {kname}({', '.join(ps)}){rt} = {call}")
    o += ["}", ""]
    KT_OUT.parent.mkdir(parents=True, exist_ok=True)
    KT_OUT.write_text("\n".join(o) + "\n", encoding="utf-8", newline="\n")


def main():
    ms = corespec.methods()
    gen_fbs(ms)
    gen_rs(ms)
    gen_kt(ms)
    print(f"records={len(RECS)} methods={len(ms)} lists={sorted(LIST_TABLES)}")


if __name__ == "__main__":
    main()
