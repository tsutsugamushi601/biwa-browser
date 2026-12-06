# Rust コア（core-rust）を使うアプリに付く R8 の規則。

# UniFFI が作る呼び出しコードは JNA が名前と並びで探す（構造体のフィールド・コールバックなど）
-keep class org.biwa.core.ffi.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn java.awt.**

# Rust（JNI）から名前で呼ばれる
-keep class org.biwa.core.BiwaNative { native <methods>; }
-keep class org.biwa.core.FastAdblock { native <methods>; }
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
