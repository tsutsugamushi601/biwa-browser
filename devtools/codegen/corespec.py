"""Rust の BiwaRustCore（lib.rs）と受け渡しの型（ai.rs ほか）を読み取る。gen_core_bridge.py が使う。

受け渡しの型は RECORDS に名前で並べる（新しく足したらここにも足す）。
欄の並び・型は Rust の struct をそのまま読むので、欄を足すだけならここは変えなくてよい。
"""
import re
from pathlib import Path

SRC = Path(__file__).resolve().parents[2] / "rust" / "crates" / "biwa-ffi" / "src"

# 名前 → 定義のあるファイル（Rust のパスにも使う）
RECORDS = {
    "ai.rs": [
        "AiActionInfo", "AiPresetInfo", "AiLlmProfile", "AiMcpServer", "AiTriggerLayout",
        "AiConfigSummary", "AiImportReport", "AiTabInput", "AiRunInput", "AiRunResult",
        "AiApprovalRequest", "AgentSessionInfo", "AgentStepResult", "AiMcpTool", "CustomizeCode",
        "CustomizePreview", "CustomizePromptText", "CustomizeHistoryItem", "SiteRuleInfo",
        "SiteInjectionJs",
    ],
    "content.rs": [
        "ExtractedArticle", "ReaderView", "EmbeddingSettings", "RagIndexReport", "SearchHit",
        "RagSearchResult", "RagStats", "RagDocument", "SynonymsReport",
    ],
    "adblock.rs": [
        "NetworkCheckInput", "NetworkCheckDecision", "CosmeticInjection", "FilterListInfo",
        "AdblockBuildReport",
    ],
    "lib.rs": ["ConnectionCheck"],
}

# 値のない列挙（Kotlin では enum class・JNI では番号）
SIMPLE_ENUMS = {"AiApprovalDecision": ("ai.rs", ["Allow", "AllowOnce", "Cancel"])}

# Kotlin の既定値（UniFFI の #[uniffi(default = …)] の代わり）
DEFAULTS = {("NetworkCheckInput", "check_mining"): "false"}

# 受け渡ししない関数（手書きの所で扱う）
SKIP_METHODS = {"new"}


def _strip_comments(s):
    return re.sub(r"//[^\n]*", "", s)


def _strip_attrs(s):
    return re.sub(r"#\[[^\]]*\]", "", s)


def split_top(s, sep=","):
    out, depth, cur = [], 0, ""
    for ch in s:
        if ch in "<([{":
            depth += 1
        elif ch in ">)]}":
            depth -= 1
        if ch == sep and depth == 0:
            out.append(cur)
            cur = ""
        else:
            cur += ch
    if cur.strip():
        out.append(cur)
    return [x.strip() for x in out if x.strip()]


def records():
    """{名前: (ファイル, [(欄, Rust の型)])}"""
    out = {}
    for f, names in RECORDS.items():
        s = _strip_comments((SRC / f).read_text(encoding="utf-8"))
        for name in names:
            m = re.search(r"pub struct " + name + r"\s*\{(.*?)\n\}", s, re.S)
            if not m:
                raise SystemExit(f"struct {name} not found in {f}")
            fields = []
            for part in split_top(_strip_attrs(m.group(1))):
                fm = re.match(r"(?:pub\s+)?(\w+)\s*:\s*(.+)$", part.strip(), re.S)
                if fm:
                    fields.append((fm.group(1), re.sub(r"\s+", "", fm.group(2))))
            out[name] = (f, fields)
    return out


def methods():
    s = (SRC / "lib.rs").read_text(encoding="utf-8")
    start = s.index("impl BiwaRustCore {")
    body = s[start:]
    end = body.find("\n}\n")
    body = body[: end + 1]
    out = []
    for m in re.finditer(r"\n    pub (async )?fn (\w+)\((.*?)\)\s*(?:->\s*(.*?))?\s*\{", body, re.S):
        is_async, name, params, ret = m.groups()
        if name in SKIP_METHODS:
            continue
        params = _strip_comments(params)
        ps = []
        for p in split_top(params):
            if p == "&self":
                continue
            a, b = p.split(":", 1)
            ps.append((a.strip(), re.sub(r"\s+", "", b)))
        out.append({"name": name, "async": bool(is_async), "params": ps,
                    "ret": re.sub(r"\s+", "", ret or "()")})
    return out
