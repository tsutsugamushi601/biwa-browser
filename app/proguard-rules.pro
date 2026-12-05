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

# OkHttp / Okio
-dontwarn okio.**
-dontwarn javax.annotation.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-dontwarn org.codehaus.mojo.animal_sniffer.*
-dontwarn okhttp3.internal.platform.ConscryptPlatform
