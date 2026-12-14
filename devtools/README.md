# 開発と検査の道具

このフォルダには、アプリには入らない道具だけを置いています。どれも、このリポジトリだけで動きます。
同じ検査は [Verify の CI](../.github/workflows/verify.yml) が、変更のたびと `v` で始まるタグを付けたときに流します。結果のログは GitHub の Actions の画面で、だれでも見られます。

## 何を確かめられるか

| Biwa の言っていること | 確かめる道具 | 中身 |
|---|---|---|
| 自由でない部品（Firebase・Google Play 開発者サービス・Crashlytics など）が入っていない | `checks` の `scan-nonfree` | Gradle の依存の一覧、APK の中の `classes*.dex` のクラス名、APK 署名ブロックの Google の依存情報ブロック（id `0x504b4453`）を調べる |
| 新しい端末の 16 KB ページで動く | `checks` の `check-16kb` | `.so` の読み込む区画の整列が 16384 以上か、APK の中の `.so` の位置が 16384 の倍数か |
| Rust の部分が外に見せる記号は `JNI_OnLoad` だけ | `checks/check_symbols.py` | `libbiwa_core.so` の記号、削った後の大きさの予算、硬さ（Full RELRO・動かせないスタック・RWX の区画が無い） |
| GPL・LGPL・AGPL の部品を使っていない | `rust` フォルダの `cargo deny check` と `cargo about` | ライセンス・既知の脆弱性・取得元。ライセンスの一覧（`THIRD_PARTY_RUST.html`）を作る |
| 広告ブロック・通信先の守り・AI の安全検査などが決めたとおりに動く | `rust` フォルダの `cargo test` | 部品ごとのテスト。SSRF の守り（biwa-net）、追跡用の付け足しの除去と国際化ドメインの表示（biwa-url）、Spotlighting・AI カスタマイズの機械検査・外部ツールの定義のすり替え検知（biwa-ai）、本文の取り出し（biwa-content）、端末内検索（biwa-rag）など |
| 既知の弱点のある部品を APK に入れていない | OSV-Scanner と `checks/gradle_lockfile.py` | APK に入る Java・Kotlin の部品（`releaseRuntimeClasspath`）と Rust の部品（`Cargo.lock`）を OSV のデータベースで調べる。見つかったら CI は失敗。調べて当たらないと分かった物だけ、理由を書いて `checks/osv-scanner.toml` で外す。組み立ての道具（APK に入らない）の結果は、記録として別に残す |
| 橋渡しのコードと文言の対応表が、元の定義とずれていない | `codegen` と `i18n` の道具 | 作り直して、リポジトリに入っている物と同じになるか |

## 使い方

APK を作ってから（`./gradlew :app:assembleDebug :core-rust:assembleRelease`）、リポジトリのいちばん上のフォルダで流します。

```bash
cargo run --manifest-path devtools/checks/Cargo.toml --bin check-16kb -- core-rust/build/rust/jniLibs app/build/outputs/apk/debug
```

```bash
python3 -I devtools/checks/check_symbols.py core-rust/build/rust/jniLibs/*/libbiwa_core.so
```

```bash
./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath > deps-release.txt
```

```bash
cargo run --manifest-path devtools/checks/Cargo.toml --bin scan-nonfree -- --deps deps-release.txt app/build/outputs/apk/debug/*.apk
```

部品の既知の弱点は、[OSV-Scanner](https://github.com/google/osv-scanner) を入れてから調べます。

```bash
python3 -I devtools/checks/gradle_lockfile.py deps-release.txt > gradle.lockfile
```

```bash
osv-scanner scan source --config devtools/checks/osv-scanner.toml -L gradle.lockfile -L rust/Cargo.lock
```

Rust のテストと監査は `rust` フォルダで流します。

```bash
cd rust && cargo test --workspace --locked && cargo clippy --workspace --all-targets --locked -- -D warnings && cargo deny check
```

`check_symbols.py` は Android NDK の `llvm-nm`・`llvm-readelf`・`llvm-strip` を使います（`ANDROID_NDK_HOME` か `ANDROID_HOME` で場所を教えます）。

## フォルダ

| フォルダ | 中身 |
|---|---|
| `checks` | `check-16kb`・`scan-nonfree`（Rust。`rust` のワークスペースとは別）、`check_symbols.py`、OSV-Scanner に渡す部品の一覧を作る `gradle_lockfile.py` と、その設定 `osv-scanner.toml` |
| `codegen` | Kotlin と Rust の橋渡しのコードを作る道具。JNI の関数か `rust/crates/biwa-ffi/schema/biwa.fbs` を変えたら、`gen_flatbuffers.ps1`（flatc 25.2.10 が要る。場所は `FLATC` で教える）、`gen_core_bridge.py` の順に流し、作られたコードも一緒に入れる |
| `i18n` | 文言の道具。Rust の `tr!` を足したり変えたりしたら `sync_core_strings.py` を流す。訳の抜けの書き出しと取り込みは `extract_missing.py`・`merge_translations.py`・`help_i18n.py` |

## 部品の更新とリリース

- **部品の更新：** [Dependabot](../.github/dependabot.yml) が月に1回、Rust・検査の道具・Gradle・GitHub Actions の部品の更新をまとめて PR にします。弱点の直った版は、月を待たずに届きます。Verify の CI が通ってから取り込みます。
- **リリース：** 手順と、リリースの説明に毎回書くこと（組み立てに使った NDK と Rust の版、APK と署名の証明書の SHA-256、Verify の CI の結果）は [RELEASING.md](RELEASING.md) にあります。

## 公開していない検査

次のものは、実機・実際のサイト・個人の環境に頼るので、このリポジトリには入れていません。作者の手元の開発用コピーで流します。

- 実機の自動テスト（ジェスチャー・全部の操作・全部の画面・データ・AI・エージェントなど）と、起動やスクロールの速さの測定
- ほかのブラウザとの比べ測り
- 実際のサイトの通信で、内蔵フィルタ（Biwa filter）が止めるべき物を止め、止めてはいけない物を止めないかの試験
- 性能を測って Baseline Profile を作るモジュール（作った Profile はリポジトリに入っています）

## テストを書くときの決まり

このリポジトリのテストには、作ったデータだけを使います。

- アドレスは `example.com`・`example.jp`・`*.example`・`*.test`・`*.invalid` のような例のための名前にする。実際のサイトのアドレスは書かない（仕組みの説明に要る有名な宛先は除く。たとえば、マイニングのスクリプトの配布元や、AI の各社の API のアドレス）。
- 自宅の LAN の例は `192.168.x.x` や `10.x.x.x` のような、どの家でも使う番地にする。
- 人の名前・メールアドレス・端末の機種名・手元のフォルダの場所は書かない。
- 実機や実際のサイトが要る試験は、このリポジトリの外に置く。
