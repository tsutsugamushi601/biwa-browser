# Biwa Browser

Android 向けの、軽くて、とことん自分好みにできる Web ブラウザです。
最初から広告と追跡を止め、ボタン・ジェスチャー・メニューを自由に組み替えられます。

オープンソースのブラウザ [Yuzu Browser](https://github.com/hazuki0x0/YuzuBrowser)（Apache-2.0）を引き継いで、今の Android に合わせて作り直しました。

**使い方の説明書：[docs/manual_ja.md](docs/manual_ja.md)**

## できること

- **広告と追跡を止める**：Brave と同じ広告ブロックの仕組みで、広告の通信を止め、空いた枠も隠します。マイニングのスクリプトや、アドレスに付く追跡用の付け足しも外します。
- **選ぶだけで始められる**：「クイックコントロール（おすすめ）」「超シンプル」「ジェスチャー重視」「片手で閲覧」「AI 活用（実験的）」の 5 つの画面の構成から選べます。迷ったら選び直すだけで元に戻ります。
- **自由に組み替えられる**：140 種類を超える操作を、ツールバーのボタン（1 つに 6 通り）、画面の端から出る扇形のメニュー、一筆書きのジェスチャー、端末のボタンなどに割り当てられます。
- **読む・残す**：本文だけを見せるリーダー、電波がなくても読める「あとで読む」、アプリの中で開く PDF、ページ全体のスクリーンショットが使えます。
- **端末の中で探す**：「あとで読む」で保存したページを、通信せずに言葉で探せます。
- **安全に使う**：HTTPS を先に試す、危ないサイトとファイルの警告、ほかのアプリを勝手に開かせない、といった守りが最初から有効です。
- **AI と外部ツール（実験的）**：自分で選んだ AI（クラウドのサービスや自宅の PC のサーバー）で、要約・翻訳・タブの比較ができます。MCP の外部ツールとの連携もできます。設定しなければ、AI のために通信することはありません。
- **18 言語**：画面とアプリの中のヘルプは 18 の言語で使えます。

## 対応している環境

- Android 8.0 以上（Android 16 まで対応）
- アプリ ID は `org.biwa.browser` です。Yuzu Browser と同じ端末に並べて入れられます。
- Yuzu Browser のテーマ（`.yuzutheme`）、設定のバックアップ（`.yuzubackup`）、スピードダイヤル（`.yuzudial`）を読み込めます。

## 入れ方

今は、配布用の APK を用意していません。自分で組み立てて入れてください（下の「組み立て方」）。

## プライバシー

開発者は、利用者の情報・使い方・クラッシュの記録を集めません。解析・クラッシュ報告・広告の部品（Firebase、Google Analytics、Crashlytics、Google Play 開発者サービスなど）は入っていません。
どんなときに何を外へ送るかは [Privacy.md](Privacy.md) にまとめています。

## 付属のツール

| フォルダ | 中身 |
|---|---|
| [pc-tools/mcp-clip-server](pc-tools/mcp-clip-server/README.md) | スマホの Biwa で見ているページを、PC のメモに保存する小さな MCP サーバー（Windows 向け） |

## 組み立て方

### 必要なもの

- JDK 21
- Android SDK（API 36）と Android NDK `29.0.14206865`
- Rust（stable）と、Android 向けのターゲット 3 つ
- cargo-ndk

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
```

```bash
cargo install --locked cargo-ndk
```

### 組み立てる

Rust の部分（`libbiwa_core.so`）も、Gradle がまとめて組み立てます。

```bash
./gradlew :app:assembleDebug
```

配る版は `:app:assembleRelease` で作ります。署名の鍵の場所とパスワードは `keystore.properties`（git に入れないファイル）に書きます。書き方は `app/build.gradle.kts` の注釈を見てください。

Windows では `gradlew` の代わりに `gradlew.bat` を使います。

### ソースの構成

| 場所 | 中身 |
|---|---|
| `app`、`browser`、`legacy`、`module/*`、`libraries/*` | アプリ本体（Kotlin） |
| `languages` | 画面の文字の訳（18 言語）と、アプリの中のヘルプ |
| `core-rust` | Rust の部分を組み立てて、アプリから呼ぶための部品 |
| `rust` | 広告ブロック・本文の取り出し・端末内の検索・AI 連携などをまとめた Rust のライブラリ |
| `pc-tools` | PC で動かす付属のツール |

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

GPL・LGPL・AGPL の部品は使っていません。Rust の部品のライセンスの一覧は、`rust` フォルダで `cargo about generate --workspace about.hbs -o THIRD_PARTY_RUST.html` を実行すると作れます（cargo-about が要ります）。

---

## English

Biwa Browser is a light, highly customizable web browser for Android 8.0 and later, forked from [Yuzu Browser](https://github.com/hazuki0x0/YuzuBrowser) (Apache-2.0).

- Ads and trackers are blocked out of the box (adblock-rust, the engine Brave uses).
- Pick one of five layouts to start, then remap 140+ actions to toolbar buttons, edge menus (Quick Control), gestures and hardware keys.
- Reader mode, offline "Read later", built-in PDF viewer, full-page screenshots and on-device search of saved pages.
- Optional, experimental AI features (summary, translation, tab comparison, MCP tools) that only talk to the endpoint you configure.
- No analytics, crash reporting or ad SDKs. The UI and in-app help are translated into 18 languages.

There is no prebuilt APK yet. Build it with `./gradlew :app:assembleDebug` (JDK 21, Android SDK 36, NDK 29.0.14206865, Rust with the three Android targets, and cargo-ndk). The user manual is in Japanese: [docs/manual_ja.md](docs/manual_ja.md).
