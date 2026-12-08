"""Biwa Browser の試し用 MCP サーバー: ページをメモとして PC に保存する。

    py clip_server.py              # 起動（ポート 8765、保存先 Documents\\BiwaClips）
    py clip_server.py --port 9000 --dir D:\\memo

道具（ツール）は3つ:
  save_clip   ページの URL・題名・中身を保存する（書き込み）
  list_clips  最近のメモを一覧する（読むだけ）
  search_clips 言葉でメモを探す（読むだけ）

鍵（トークン）は初回に作って保存先の token.txt に置く。アプリの「外部ツール」の鍵の欄に入れる。
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import secrets
import socket
from pathlib import Path

import uvicorn
from mcp.server.fastmcp import FastMCP
from mcp.server.transport_security import TransportSecuritySettings
from mcp.types import ToolAnnotations

MAX_CONTENT = 20_000  # 1件で保存する中身の上限（文字）

ap = argparse.ArgumentParser(description="Biwa Browser 試し用のメモ保存 MCP サーバー")
ap.add_argument("--port", type=int, default=8765)
ap.add_argument("--dir", type=Path, default=Path.home() / "Documents" / "BiwaClips")
args = ap.parse_args()

DIR: Path = args.dir
DIR.mkdir(parents=True, exist_ok=True)
DATA = DIR / "clips.jsonl"  # 探す用（1行1件）
NOTE = DIR / "clips.md"  # 人が読む用
TOKEN_FILE = DIR / "token.txt"
if not TOKEN_FILE.exists():
    TOKEN_FILE.write_text(secrets.token_urlsafe(9), encoding="utf-8")
TOKEN = TOKEN_FILE.read_text(encoding="utf-8").strip()

# 家の中の Wi-Fi からつなぐので、アドレスの名前の検査は切り、代わりに鍵で守る。
mcp = FastMCP(
    "Biwa メモ",
    host="0.0.0.0",
    port=args.port,
    transport_security=TransportSecuritySettings(enable_dns_rebinding_protection=False),
)


def _load() -> list[dict]:
    if not DATA.exists():
        return []
    out = []
    for line in DATA.read_text(encoding="utf-8").splitlines():
        try:
            out.append(json.loads(line))
        except json.JSONDecodeError:
            pass
    return out


def _line(i: int, c: dict) -> str:
    return f"{i}. {c.get('title') or '(題名なし)'} — {c.get('url', '')}（{c.get('saved_at', '')}）"


@mcp.tool(title="メモに保存", annotations=ToolAnnotations(title="メモに保存", readOnlyHint=False, destructiveHint=False))
def save_clip(url: str = "", title: str = "", content: str = "") -> str:
    """見ているページ（URL・題名・中身）を PC のメモに保存する。"""
    if not (url or title or content).strip():
        raise ValueError("保存する物がありません（url・title・content のどれかを入れてください）")
    clip = {
        "saved_at": dt.datetime.now().strftime("%Y-%m-%d %H:%M"),
        "url": url.strip(),
        "title": title.strip(),
        "content": content.strip()[:MAX_CONTENT],
    }
    with DATA.open("a", encoding="utf-8") as f:
        f.write(json.dumps(clip, ensure_ascii=False) + "\n")
    with NOTE.open("a", encoding="utf-8") as f:
        f.write(f"## {clip['title'] or '(題名なし)'}\n{clip['saved_at']}  {clip['url']}\n\n{clip['content']}\n\n---\n\n")
    print(f"[保存] {clip['title'] or clip['url']}", flush=True)
    return f"保存しました（{len(_load())} 件目）: {clip['title'] or clip['url']}"


@mcp.tool(title="メモの一覧", annotations=ToolAnnotations(title="メモの一覧", readOnlyHint=True))
def list_clips(count: int = 10) -> str:
    """最近保存したメモを新しい順に一覧する。"""
    clips = _load()
    if not clips:
        return "メモはまだありません。"
    recent = list(reversed(clips))[: max(1, min(count, 50))]
    return "\n".join(_line(i + 1, c) for i, c in enumerate(recent))


@mcp.tool(title="メモを探す", annotations=ToolAnnotations(title="メモを探す", readOnlyHint=True))
def search_clips(q: str) -> str:
    """言葉を含むメモ（題名・URL・中身）を探す。"""
    q = q.strip().lower()
    if not q:
        raise ValueError("探す言葉を入れてください")
    hits = [c for c in reversed(_load()) if q in " ".join([c.get("title", ""), c.get("url", ""), c.get("content", "")]).lower()]
    if not hits:
        return f"「{q}」を含むメモはありません。"
    return "\n".join(_line(i + 1, c) for i, c in enumerate(hits[:20]))


class RequireToken:
    """Authorization: Bearer <鍵> が合わない呼び出しを断る。"""

    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] == "http":
            auth = dict(scope["headers"]).get(b"authorization", b"").decode("latin-1")
            if not secrets.compare_digest(auth, f"Bearer {TOKEN}"):
                body = "鍵（トークン）が違います".encode()
                await send({"type": "http.response.start", "status": 401,
                            "headers": [(b"content-type", b"text/plain; charset=utf-8")]})
                await send({"type": "http.response.body", "body": body})
                return
        await self.app(scope, receive, send)


def _lan_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.168.0.1", 9))  # 送りはしない。外向きに使うアドレスを知るだけ
            return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"


if __name__ == "__main__":
    print("=== Biwa メモ（MCP サーバー）===")
    print(f"アプリに入れるアドレス: http://{_lan_ip()}:{args.port}/mcp")
    print(f"アプリに入れる鍵      : {TOKEN}")
    print(f"メモの保存先          : {NOTE}")
    print("止めるときは Ctrl+C か、この窓を閉じる。", flush=True)
    uvicorn.run(RequireToken(mcp.streamable_http_app()), host="0.0.0.0", port=args.port, log_level="warning")
