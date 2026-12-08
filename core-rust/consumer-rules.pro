# Rust コア（core-rust）を使うアプリに付く R8 の規則。

# 手書きの JNI: Rust の JNI_OnLoad がクラス名・関数名で external fun をまとめて登録する
# （1つでも欠けるとそのクラスの登録が丸ごと失敗するので、使っていなくても消さない・名前を変えない）
-keepclasseswithmembers, includedescriptorclasses class org.biwa.core.** { native <methods>; }
# Rust が例外を作るときに名前で呼ぶ
-keep class org.biwa.core.CoreException { public static org.biwa.core.CoreException fromNative(int, java.lang.String, java.lang.String); }
# Rust が少しずつ届く結果（AI の文章など）を渡すときに名前で呼ぶ
-keep class org.biwa.core.ffi.SinkBridge { public static void dispatch(java.lang.Object, int, java.lang.String, java.lang.String, java.lang.String, int, byte[]); }
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
