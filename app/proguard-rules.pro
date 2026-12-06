# アプリ全体の R8 ルール（Rust コアの JNA・UniFFI 用は core-rust/consumer-rules.pro）

# レイアウトの XML から名前で読む behavior
-keep class jp.hazuki.yuzubrowser.legacy.utils.view.behavior.** { *; }

-keepattributes *Annotation*,EnclosingMethod,Signature,SourceFile,LineNumberTable
-keeppackagenames org.jsoup.nodes

# Kotlin コルーチン
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

-keepclassmembers class * implements android.os.Parcelable {
  public static final android.os.Parcelable$Creator CREATOR;
}

# Moshi
-keepclassmembers class ** {
  @com.squareup.moshi.FromJson *;
  @com.squareup.moshi.ToJson *;
}

# OkHttp 5 は自分の R8 ルールを持っている。Okio の注釈だけ黙らせる
-dontwarn javax.annotation.**
