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
cd rust && cargo clippy --workspace --all-targets -- -D warnings && cargo deny check
```

## コミット

- 1 つのコミットに 1 つの話。1 行目に短い要約、1 行空けて詳しい説明。
- 不要な空白がないかを `git diff --check` で確かめる。

## 不具合の報告

再現の手順、アプリの版（設定 → このアプリについて）、Android の版と端末名を書く。
落ちたときは logcat があると原因を早く絞れる。
