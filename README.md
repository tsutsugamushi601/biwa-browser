# Biwa Browser

Android 向けの、軽くて、とことん自分好みにできる Web ブラウザです。
最初から広告と追跡を止め、ボタン・ジェスチャー・メニューを自由に組み替えられます。

オープンソースのブラウザ [Yuzu Browser](https://github.com/hazuki0x0/YuzuBrowser)（Apache-2.0）を引き継いで、今の Android に合わせて作り直しました。

**使い方の説明書：[日本語](docs/manual_ja.md) ／ [English](docs/manual_en.md)**

## できること

- **広告と追跡を止める**：Brave と同じ広告ブロックの仕組みで、広告の通信を止め、空いた枠も隠します。マイニングのスクリプトや、アドレスに付く追跡用の付け足しも外します。
- **選ぶだけで始められる**：「クイックコントロール（おすすめ）」「超シンプル」「ジェスチャー重視」「片手で閲覧」「AI 活用（実験的）」の 5 つの画面の構成から選べます。迷ったら選び直すだけで元に戻ります。
- **自由に組み替えられる**：140 種類を超える操作を、ツールバーのボタン（1 つに 6 通り）、画面の端から出る扇形のメニュー、一筆書きのジェスチャー、端末のボタンなどに割り当てられます。
- **読む・残す**：本文だけを見せるリーダー、電波がなくても読める「あとで読む」、アプリの中で開く PDF、ページ全体のスクリーンショットが使えます。
- **端末の中で探す**：「あとで読む」で保存したページを、通信せずに言葉で探せます。
- **安全に使う**：HTTPS を先に試す、危ないサイトとファイルの警告、ほかのアプリを勝手に開かせない、といった守りが最初から有効です。
- **AI と外部ツール（実験的）**：自分で選んだ AI（クラウドのサービスや自宅の PC のサーバー）で、要約・翻訳・タブの比較ができます。MCP の外部ツールとの連携もできます。設定しなければ、AI のために通信することはありません。
- **18 言語**：画面とアプリの中のヘルプは 18 の言語で使えます。

## 作り

### 全体の形

```
┌──────────────────────── Android アプリ（Kotlin） ────────────────────────┐
│  画面・タブ・ツールバー・ジェスチャー（Yuzu Browser を引き継いだ部分）      │
│  ページの表示 … Android の WebView                                          │
│  WebView の通信の横取り（shouldInterceptRequest）・ページに入れるスクリプト  │
└──────────────┬──────────────────────────────────────────────┬──────────┘
               │ 手書きの JNI（FlatBuffers / UTF-8 の byte[]）  │
┌──────────────┴──── libbiwa_core.so（Rust、1つの共有ライブラリ）─┴──────────┐
│  広告ブロック │ 本文の取り出し │ 端末内検索 │ AI・MCP │ URL の照合 │ 通信  │
└────────────────────────────────────────────────────────────────────────────┘
```

- ページの表示は、Android に入っている WebView に任せます。表示の仕組みを自前で持たないので、APK が小さく（配る版で約 33 MB）、表示の部分は Android の更新で新しくなります。
- 画面・タブ・カスタマイズの仕組みは、Yuzu Browser の Kotlin と Java のコードを引き継ぎ、今の Android（targetSdk 36、16 KB ページの端末）に合わせて直しました。
- 広告ブロック・本文の取り出し・端末内検索・AI と外部ツールの連携・URL の照合・通信は、Rust で書いて 1 つの共有ライブラリ（`libbiwa_core.so`）にまとめています。速さが要る所と、壊れた入力を受けても落ちてはいけない所を Rust に寄せた形です。

### Kotlin と Rust のつなぎ方

道具が作るつなぎの層は使わず、JNI を手で書いています。通信 1 件ごとに呼ばれる所があるため、往復の手間を減らすことを優先しました。

| 決まり | 中身 |
|---|---|
| 登録 | `JNI_OnLoad` で Kotlin の `external fun` をまとめて登録します（RegisterNatives）。外に見せる記号は `JNI_OnLoad` だけです |
| データの渡し方 | 短い文字（URL など）は文字のまま、長い文字（HTML など）は UTF-8 の `byte[]`、一覧や入れ子のデータは FlatBuffers（`rust/crates/biwa-ffi/schema/biwa.fbs`）で 1 回で渡します |
| 広告ブロックの近道 | 通信ごとの判定は、文字を直接受けて結果をビットの数字で返します。実機で Rust の中は約 25 µs でした（以前の UniFFI 経由では約 150〜240 µs） |
| 時間のかかる処理 | Kotlin は `Dispatchers.IO` から呼び、Rust は共有の tokio ランタイムで動かします。Kotlin からは `suspend fun` に見えます。取り消しは呼び出しの番号で行います |
| 少しずつ届く結果 | AI の文章は、16 ms ごとにまとめて Kotlin へ渡します（1 文字ずつ往復しません） |
| 落ちない | 入口はすべて panic を受け止めます（配る版も `panic = "unwind"`）。Rust の不具合はアプリを落とさず、Kotlin の例外（`CoreException`）になります |
| 後片付け | Rust の物は番号にして Kotlin に預け、持ち主が GC で片付けられたあと（PhantomReference）に 1 回だけ解放します |

### Rust の部品

`rust/crates` の 8 つの部品を、`biwa-ffi` が 1 つの `.so` にまとめます。

| 部品 | 役目 | おもに使っているもの |
|---|---|---|
| `biwa-ffi` | Kotlin から呼ぶ唯一の窓口。JNI・データの変換・tokio ランタイム | jni、flatbuffers |
| `biwa-adblock` | 広告ブロック。フィルタ一覧の取得と組み立て、照合、マイニング対策、「広告ブロックを切って」の壁の見分け | adblock-rust（Brave） |
| `biwa-content` | HTML の浄化と本文の取り出し（リーダー・AI・端末内検索の土台）、ブックマークの HTML、ヘルプの訳当て | lol_html、dom_smoothie |
| `biwa-rag` | 保存したページの端末内検索 | SQLite（rusqlite で同梱）、FTS5、sqlite-vec |
| `biwa-ai` | AI の呼び出し、外部ツール（MCP）、AI の操作とプリセット、Web エージェント、AI でカスタマイズ | genai、rmcp |
| `biwa-net` | 共通の HTTP 通信と、通信先の守り（SSRF 対策） | reqwest、rustls（aws-lc-rs） |
| `biwa-url` | サイトごとの設定の URL パターン、ユーザースクリプトの見出し、国際化ドメインの表示 | fancy-regex、idna |
| `biwa-i18n` | Rust が出す文言を、端末の言語で出す（訳は Android の文字列資源から受け取る） | — |

### 広告ブロックの流れ

1. **通信を止める。** WebView の通信はすべて `shouldInterceptRequest` を通り、Rust の adblock-rust で照合します。Service Worker が出す通信も止めます。
2. **空いた枠を隠す。** 文書の始めに入れるスクリプトと Kotlin がメッセージでやり取りして、隠す CSS とスクリプトレットを入れます。あとから現れた要素も、class と id を Rust で照合して隠します。
3. **すぐ使えるようにする。** 組み上げたエンジンは版付きのバイナリ（`engine.dat`）に保存し、次の起動では読むだけにしています。有効な一覧と利用者のルールの指紋が変わったときだけ作り直し、作り終えてから丸ごと差し替えます（照合中の通信は古いほうを最後まで使えます）。
4. **Ad-Shield への対策。** 広告を入れ直す仕組み（Ad-Shield）は、通信を止めるとページごと壊れます。そこで、Ad-Shield の読み込み元へ通信したサイトだけを覚えて、そのサイトにだけ tinyShield（MPL-2.0）を入れ、広告を差し込む処理だけを止めます。どのページにも入れると遅くなるためです。

### 本文の取り出しと端末内検索

- **本文の取り出し：** lol_html で、見えない物（script、style、hidden、`display:none` など）と、見えない制御文字（Unicode Tag など）を取り除きます。そのうえで dom_smoothie（Readability 方式）で本文を選び、リーダー用の HTML と、AI・検索用の Markdown にします。
- **端末内検索：** 保存したページを小片に分けて SQLite に入れます。
  - 言葉で探すときは FTS5 の trigram（3 文字ずつの索引）を使い、日本語でも引けます。2 文字以下の言葉は LIKE で探します。
  - 意味で探すときは sqlite-vec でベクトルを引きます（埋め込みの接続先を設定したときだけ）。
  - 2 つの結果は RRF（Reciprocal Rank Fusion）で 1 つの順位にまとめます。
  - 入れるのは、利用者が「あとで読む」などで保存したページだけです。

### 通信・暗号・秘密の保管

- **Rust の通信：** reqwest と rustls（暗号は aws-lc-rs）を使います。耐量子の鍵交換（X25519MLKEM768）に対応し、証明書は Android の検証器（rustls-platform-verifier）で確かめます。AI や外部ツールは自宅の LAN のサーバーも使えるので、通信先は一律には止めず、決まった危ない宛先だけを止めます。
- **HTTPS を先に試す：** Chrome の HTTPS-Upgrades と同じ考え方です。
  - `http://` のページを開くときは、まず `https://` で開きます。
  - つながらない、証明書が合わない、http に戻された、のどれかなら、そのサイトは 7 日の間 http で開きます。
  - 5 秒待っても応えがないときは、http で開き直します（これは覚えません）。
  - 端末の中・自宅の LAN・IP アドレスを直接書いたもの・独自のポートは試しません。
- **秘密の保管：** AI の API キーや MCP のトークンは、Google Tink（AES256-GCM）で暗号化して Jetpack DataStore に置きます。暗号の鍵は、Android Keystore の取り出せない鍵で包んでいます。AI の設定ファイルには秘密を書かず、参照名だけを持ちます。

### AI と外部ツール

- **AI の呼び出し：** genai で、利用者が選んだクラウドのサービスや自宅の PC のサーバーにつなぎます。外へ送る前の確認は、Rust が依頼を出し、Kotlin が画面で利用者に聞いて答えを返します。
- **外部ツール（MCP）：** rmcp（Streamable HTTP）でつなぎます。承認したツールの定義は SHA-256 の指紋で覚えていて、サーバーの側で中身がすり替わったら、使う前にもう一度承認を求めます。
- **Web エージェント（試験的）：** ページに隠れた悪い命令に乗っ取られないよう、何重にも守っています。
  - いつものタブとは切り離した WebView で動きます。
  - AI に渡すのは見えている文字だけで、Rust でも見えない文字を消します。
  - ページの文字は「データ」だとわかる形で渡します（Spotlighting）。
  - 始めたサイトの中だけで動き、1 回の作業は 12 手までです。
  - 送信・購入・削除などは毎回確認します。
  - 答えの中の画像は文字に置き換えます（外の画像を読み込ませて中身を送らせる手口を防ぐため）。
- **AI でカスタマイズ：** AI が作った案（JSON）を Rust が機械で調べて、危なさの等級を決めます。反映は利用者が承認したあとだけで、直前の状態を履歴に残して戻せます。

### 速さのための工夫

- **WebView の読み込みを 2 回に分ける：** アプリが立ち上がった直後に、画面のスレッドを使わない分だけを裏で進めます。残りは最初の画面が出たあとに流します。
- **Baseline Profile：** 配る版には起動を速くするための情報（Baseline Profile）を入れています。
- **Rust のライブラリ：** `opt-level = "s"`、`lto = "fat"`、`codegen-units = 1` で作ります。実機で `"z"` と比べて、`.so` が 1 割ほど大きくなる代わりに通信 1 件の判定が速い `"s"` を選びました（広告ブロックの判定の p95 が 1.42 → 0.76 ms）。

### おもに使っている技術

| 分野 | 使っているもの |
|---|---|
| アプリ | Kotlin 2.4、Android SDK 36（minSdk 26）、Hilt、Room、AndroidX WebKit、OkHttp、Moshi、Media3、WorkManager、DataStore、Tink |
| Rust | edition 2024、tokio、adblock-rust、lol_html、dom_smoothie、rusqlite（SQLite 同梱）、sqlite-vec、reqwest、rustls、genai、rmcp、FlatBuffers |
| PDF | PDF.js（アプリの中で PDF を開く） |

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
| `devtools` | アプリには入らない、開発と検査の道具（16 KB 整列・自由でない部品・外に見せる記号の検査、コードを作る道具）。くわしくは [devtools/README.md](devtools/README.md) |

テストと検査は、変更のたびに [Verify の CI](.github/workflows/verify.yml) が流します。結果は GitHub の Actions の画面で、だれでも見られます。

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

Under the hood, pages are rendered by the system WebView, while ad blocking (adblock-rust), content extraction (lol_html, dom_smoothie), on-device hybrid search (SQLite FTS5 trigram + sqlite-vec, merged with RRF), AI/MCP (genai, rmcp) and networking (reqwest, rustls with aws-lc-rs) live in a single Rust library, `libbiwa_core.so`. Kotlin talks to it through hand-written JNI, passing bulk data as FlatBuffers; the per-request ad-block check returns a bit field in about 25 µs. See the Japanese section "作り" above for details.

Download the APK from [Releases](https://github.com/tsutsugamushi601/biwa-browser/releases/latest), or build it yourself with `./gradlew :app:assembleDebug` (JDK 21, Android SDK 36, NDK 29.0.14206865, Rust with the three Android targets, and cargo-ndk). User manual: [docs/manual_en.md](docs/manual_en.md). Tests and release checks (16 KB alignment, no non-free components, exported symbols, license audit) run in the public [Verify workflow](.github/workflows/verify.yml); see [devtools/README.md](devtools/README.md) (in Japanese).
