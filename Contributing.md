# Biwa Browser への協力の手引き

## 決まり

- 新しいコードは Kotlin（アプリ）か Rust（`rust/` の共有ライブラリと道具）で書く。Java・Python は足さない。
  WebView の中で動く JavaScript・HTML・CSS だけは例外。
- 新しいファイルのライセンスは Apache-2.0。GPL / LGPL / AGPL の部品は入れない（`cargo deny check` が弾く）。
- Firebase・Google Play 開発者サービス・解析・クラッシュ収集の部品は入れない（CI の `scan-nonfree` が弾く）。
- Rust の公開関数は FFI 境界でパニックさせず `Result` で返す。
- コードの整形だけ・並べ替えだけの変更は、ほかの変更と混ぜない。

## 変更を出す前に

```powershell
.\gradlew.bat :app:assembleDebug testDebugUnitTest
cd rust; cargo test --workspace; cargo clippy --workspace --all-targets -- -D warnings; cargo deny check
```

CI（`.github/workflows/ci.yml`）は上に加えて、16 KB ページ整列と非フリー部品の検査を行う。

## コミット

- 1つのコミットに1つの話。1行目に短い要約、1行空けて詳しい説明。
- 不要な空白がないかを `git diff --check` で確かめる。

## 不具合の報告

再現の手順、アプリの版（設定 → アプリについて）、Android の版と端末名を書く。
落ちたときは logcat があると原因を早く絞れる。
