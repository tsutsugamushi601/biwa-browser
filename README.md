# Biwa Browser

[Yuzu Browser](https://github.com/hazuki0x0/YuzuBrowser)（Apache-2.0）をフォークして近代化した Android ブラウザ。
Yuzu の自由なカスタマイズ（ツールバー・ジェスチャー・クイックコントロール・アクション）をそのまま受け継ぎ、
広告ブロック・本文抽出・端末内検索・AI/MCP 連携・Web エージェントを Rust 製の共有ライブラリ `libbiwa_core.so` 1つにまとめている。

- 対応: Android 8.0（API 26）以上。`compileSdk`・`targetSdk` は 36。
- アプリ ID: `org.biwa.browser`（コードのパッケージ名 `jp.hazuki.yuzubrowser.*` は元のまま）。
- Firebase・Google の解析/広告部品などの非フリー部品は入れない（CI で毎回検査）。AI 機能は利用者が設定した接続先にだけ通信する。

## 文書

| 文書 | 中身 |
|---|---|
| [IMPLEMENTATION_SPEC.md](IMPLEMENTATION_SPEC.md) | 仕様（制約・構成・Phase 0〜5 の完了条件） |
| [rust/README.md](rust/README.md) | Rust コアの道具・コマンド・広告ブロックとエージェントの守りの仕組み・CI |
| [tools/devicetest/README.md](tools/devicetest/README.md) | 実機テストと速さの計測 |
| [Privacy.md](Privacy.md) | プライバシー |

## 言語

アプリは Kotlin、共有ライブラリと検査の道具は Rust。ビルド設定も Kotlin（`*.gradle.kts`・`buildSrc`）。
ほかの言語は、WebView の中で動く物（ページに入れる JavaScript・ヘルプやスピードダイヤルの HTML/CSS）と、
設定・データのファイル（XML・JSON・TOML・YAML）だけ。

## ビルド

必要な道具（JDK・NDK・Rust・cargo-ndk）は [rust/README.md](rust/README.md) の「必要な道具」を参照。

```powershell
.\gradlew.bat :app:assembleDebug        # Rust コアごと APK を作る
.\gradlew.bat testDebugUnitTest         # Kotlin の単体テスト
cd rust; cargo test --workspace         # Rust の単体テスト
```

リリース版の署名は `keystore.properties`（git に入れない）に書く。書き方は `app/build.gradle.kts` の注釈を参照。

## テーマ

Yuzu Browser のテーマパック（`.yuzutheme`）をそのまま読み込める。

## ライセンス

    Copyright (C) 2017-2021 Hazuki
    Copyright (C) 2026 Biwa Browser contributors

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

        https://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.

Rust の部品のライセンス一覧は `cargo about`（[rust/README.md](rust/README.md)）で作る。
