# Biwa Browser

Android 向けの、軽くて、とことん自分好みにできる Web ブラウザです。
最初から広告と追跡を止め、ボタン・ジェスチャー・メニューを自由に組み替えられます。

オープンソースのブラウザ [Yuzu Browser](https://github.com/hazuki0x0/YuzuBrowser)（Apache-2.0）を引き継いで、今の Android に合わせて作り直しました。

**使い方の説明書：[日本語](docs/manual_ja.md) ／ [English](docs/manual_en.md)**

## おすすめポイント

### 1. 入れたその日から、広告のない画面
設定は要りません。Brave と同じ広告ブロックの仕組み（adblock-rust）が最初から動き、広告と追跡の通信を止めます。
止めたあとに残る空いた枠も隠し、あとから足される広告も見張ります。AdGuard 日本語フィルタに対応し、広告を無理に入れ直す仕組み（Ad-Shield）や「広告ブロックを切って」の覆い、勝手に仮想通貨を掘るスクリプトにも手を打っています。

### 2. 迷わず始めて、とことん自分好みに
最初は 5 つの画面の構成（「クイックコントロール（おすすめ）」「超シンプル」「ジェスチャー重視」「片手で閲覧」「AI 活用（実験的）」）から選ぶだけ。合わなければ選び直せば元に戻ります。
慣れてきたら、Yuzu Browser 譲りの自由さが待っています。140 種類を超える操作を、ツールバーのボタン（1 つに 6 通り）、画面の端から出る扇形のメニュー、一筆書きのジェスチャー、端末のボタンに割り当てられます。

### 3. あなたのことは何も集めない
利用状況を集める部品・クラッシュ報告・広告の部品（Firebase、Google Analytics、Crashlytics、Google Play 開発者サービスなど）は一切入っていません。
ページを見ること以外で外へ通信するのは、利用者が使うと決めた機能だけです。AI の API キーなどは、端末から取り出せない鍵で暗号化して保管します。

### 4. 守りは最初から有効
HTTPS を先に試す、危ないサイトの警告、ページがほかのアプリを勝手に開くのを止める、`.apk` などの危ないファイルを保存する前の警告。どれも、はじめから有効です。
プライベートモードの間は、画面の撮影や「最近使ったアプリ」の一覧にも映りません。

### 5. 読んだページが、自分だけの資料になる
本文だけを見せるリーダー、電波がなくても読める「あとで読む」、アプリの中で開く PDF、ページ全体のスクリーンショット。
「あとで読む」で保存したページは、通信せずに端末の中で言葉で探せます。日本語の 2〜3 文字の言葉でも見つかります。

### 6. AI は、使いたい人だけ、自分で選んだ先へ
要約・翻訳・タブの比較などを、自分で選んだ AI（クラウドのサービスや自宅の PC のサーバー）で使えます（実験的）。設定しなければ、AI のために通信することはありません。
「AI ボタンを長押ししたら翻訳」のように言葉で頼むと、ボタンの配置などの案を AI が作ります。反映は承認したあとだけで、20 回までさかのぼって元に戻せます。MCP の外部ツールにもつなげます。

### 7. 軽くて、乗り換えも簡単
ページの表示には Android の WebView を使うので、配る版の APK は約 33 MB です。画面とヘルプは 18 言語に対応しています。
Yuzu Browser のテーマ・設定のバックアップ・スピードダイヤルをそのまま読み込めて、同じ端末に並べて入れることもできます。

## 対応している環境

- Android 8.0 以上（Android 16 まで対応）
- アプリ ID は `org.biwa.browser` です。Yuzu Browser と同じ端末に並べて入れられます。
- Yuzu Browser のテーマ（`.yuzutheme`）、設定のバックアップ（`.yuzubackup`）、スピードダイヤル（`.yuzudial`）を読み込めます。

## 入れ方

1. [リリースのページ](https://github.com/tsutsugamushi601/biwa-browser/releases/latest) から `BiwaBrowser-<版>-release.apk` をスマホに落とします。
2. ファイルを開き、「この提供元のアプリを許可」と聞かれたら許可して入れます。

自分で組み立てて入れることもできます（下の「組み立て方」）。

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

- **No ads from day one.** Ads and trackers are blocked out of the box with adblock-rust, the engine Brave uses. Empty ad slots are hidden, and ad reinsertion (Ad-Shield), anti-adblock walls and coin miners are handled too.
- **Easy to start, endless to customize.** Pick one of five layouts to start, then remap 140+ actions to toolbar buttons (six per button), edge menus (Quick Control), gestures and hardware keys.
- **Secure by default.** HTTPS-first, Safe Browsing, blocking of unwanted app launches and warnings for risky downloads are all on from the start.
- Reader mode, offline "Read later", built-in PDF viewer, full-page screenshots and on-device search of saved pages.
- Optional, experimental AI features (summary, translation, tab comparison, MCP tools) that only talk to the endpoint you configure.
- No analytics, crash reporting or ad SDKs. The UI and in-app help are translated into 18 languages.

Download the APK from [Releases](https://github.com/tsutsugamushi601/biwa-browser/releases/latest), or build it yourself with `./gradlew :app:assembleDebug` (JDK 21, Android SDK 36, NDK 29.0.14206865, Rust with the three Android targets, and cargo-ndk). User manual: [docs/manual_en.md](docs/manual_en.md).
