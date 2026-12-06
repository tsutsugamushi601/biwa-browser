# Biwa Browser

[Yuzu Browser](https://github.com/hazuki0x0/YuzuBrowser)（Apache-2.0）をフォークして近代化した Android ブラウザ。
Yuzu のツールバー・ジェスチャー・アクションのカスタマイズはそのままに、広告ブロック・本文抽出・端末内検索・
AI/MCP 連携・Web エージェントを Rust 製の共有ライブラリ `libbiwa_core.so` 1つにまとめている。

- Android 8.0（API 26）以上。アプリ ID は `org.biwa.browser`。
- Firebase・Google の解析/広告部品は入っていない。AI 機能は利用者が設定した接続先にだけ通信する。

## 文書

| 文書 | 中身 |
|---|---|
| [IMPLEMENTATION_SPEC.md](IMPLEMENTATION_SPEC.md) | 仕様（制約・構成・Phase 0〜5 の完了条件） |
| [rust/README.md](rust/README.md) | Rust コアの道具・コマンド・広告ブロックとエージェントの守りの仕組み・CI |
| [Privacy.md](Privacy.md) | プライバシー |

## ビルド

Rust（Android ターゲット 3つ）・`cargo-ndk`・NDK `29.0.14206865`・JDK 21 が要る（詳しくは `rust/README.md`）。

```sh
./gradlew :app:assembleDebug       # Rust コアごと APK を作る
cd rust && cargo test --workspace   # Rust の単体テスト
```

リリース署名は `keystore.properties`（git に入れない）に書く。書き方は `app/build.gradle.kts` の先頭。

## ライセンス

Apache License 2.0（[LICENSE](LICENSE)）。Yuzu Browser 由来の部分は Copyright (C) 2017-2021 Hazuki。
Rust の部品のライセンス一覧は CI の成果物 `THIRD_PARTY_RUST.html`。
