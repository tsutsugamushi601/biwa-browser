# リリースの手順

Biwa Browser の版を出すときの手順と、リリースの説明に毎回書くことです。

## 1. 版を上げる

`buildSrc/src/main/java/Dependencies.kt` の `AppVersions` を上げます。

- `version_name`：`1.1.0` のような版
- `version_code`：版を数字にした物（`1.1.0` なら `1_001_000`）。前より大きくないと上書きで入りません

Rust の部品の版（`rust/Cargo.toml` の `[workspace.package]` の `version`）も同じ版にそろえ、`cargo check` で `rust/Cargo.lock` も更新します。

## 2. 公開の検査を通す

`main` に入れたら、[Verify の CI](../.github/workflows/verify.yml) が全部通っているのを確かめます。テスト・16 KB 整列・記号・自由でない部品・APK に入る部品の既知の弱点を調べます。
実機の試験など、公開していない検査は手元の開発用コピーで流します。

## 3. 署名した APK を作る

署名の鍵（`biwa-release.jks`）と `keystore.properties` を、リポジトリのいちばん上のフォルダに置いてから作ります。どちらも git には入りません（`.gitignore`）。

```bash
./gradlew :app:assembleRelease
```

APK と署名の証明書の SHA-256 を控えます。

```bash
sha256sum app/build/outputs/apk/release/*.apk
```

```bash
"$ANDROID_HOME"/build-tools/*/apksigner verify --print-certs app/build/outputs/apk/release/*.apk | grep SHA-256
```

**同じ鍵で署名し続けます。** 別の鍵の APK は、入っているアプリに上書きできません。

## 4. タグとリリース

1. `main` の、APK を作ったコミットに `v1.1.0` のようなタグを付けます。タグを付けると Verify の CI がもう一度流れ、その版の検査の記録が残ります。
2. GitHub の Releases で、そのタグからリリースを作り、APK を添付します。説明は下のひな形で書きます。
3. 添付した APK の SHA-256 が、控えた値と同じか確かめます。

## リリースの説明のひな形

```markdown
## 変わったこと

- （利用者に見える変更を短く）

## 入れ方

下の `BiwaBrowser-<版>-release.apk` をスマホに落として開きます。今の版の上に、そのまま上書きで入ります。

- Android 8.0 以上（arm64・armeabi-v7a）
- 使い方：[説明書](https://github.com/tsutsugamushi601/biwa-browser/blob/main/docs/manual_ja.md)

## 検査と組み立て

| 項目 | 値 |
|---|---|
| Verify の CI | （タグで流れた run の URL） |
| Android NDK | （例：29.0.14206865） |
| Rust | （`rustc --version` の結果） |
| APK の SHA-256 | （値） |
| 署名の証明書の SHA-256 | `cecdea3de36528296ec5085234d662d4f52ebc3cab9762499623abb449078627` |
```

署名の証明書の SHA-256 は、鍵を替えない限り毎回同じです。
