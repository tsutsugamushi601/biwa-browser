# Biwa Browser への協力の手引き

## 決まり

- 新しいコードは Kotlin（アプリ）か Rust（`rust/` の共有ライブラリ）で書く。Java は足さない。
  WebView の中で動く JavaScript・HTML・CSS だけは例外。
- 新しいファイルのライセンスは Apache-2.0。GPL / LGPL / AGPL の部品は入れない（`rust` フォルダの `cargo deny check` が弾く）。
- Firebase・Google Play 開発者サービス・解析・クラッシュ収集の部品は入れない。
- Rust の公開関数は、アプリとの境目でパニックさせず `Result` で返す。
- コードの整形だけ・並べ替えだけの変更は、ほかの変更と混ぜない。

## 変更を出す前に

組み立て方は [README.md](README.md) の「組み立て方」を見てください。出す前に、少なくとも次の 2 つが通ることを確かめてください。

```bash
./gradlew :app:assembleDebug
```

```bash
cd rust && cargo test --workspace --locked && cargo clippy --workspace --all-targets --locked -- -D warnings && cargo deny check
```

プルリクエストを出すと、[Verify の CI](.github/workflows/verify.yml) が同じ検査に加えて、16 KB 整列・外に見せる記号・自由でない部品・作ってあるコードのずれを確かめます。
それぞれの道具の使い方は [devtools/README.md](devtools/README.md) にあります。

- JNI の関数か `rust/crates/biwa-ffi/schema/biwa.fbs` を変えたら、`devtools/codegen` の道具でコードを作り直し、作られたコードも一緒に入れる。
- Rust の画面の文言（`tr!`）を足したり変えたりしたら、`python3 -I devtools/i18n/sync_core_strings.py` を流す。

## テスト

- テストには作ったデータだけを使う。アドレスは `example.com`・`*.example`・`*.test`・`*.invalid` のような例のための名前にし、実際のサイトのアドレス・人の名前・メールアドレス・端末の機種名・手元のフォルダの場所は書かない（くわしくは [devtools/README.md](devtools/README.md) の「テストを書くときの決まり」）。
- 実機や実際のサイトが要る試験は、このリポジトリに入れない。

## コミット

- 1 つのコミットに 1 つの話。1 行目に短い要約、1 行空けて詳しい説明。
- 不要な空白がないかを `git diff --check` で確かめる。

## 不具合の報告

再現の手順、アプリの版（設定 → このアプリについて）、Android の版と端末名を書く。
落ちたときは logcat があると原因を早く絞れる。
