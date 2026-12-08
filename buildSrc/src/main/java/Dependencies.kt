/*
 * Copyright (C) 2017-2021 Hazuki
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

object Build {
    const val compile_sdk_version = 36
    const val min_sdk_version = 26
    const val target_sdk_version = 36
    // Rust コア（core-rust）を組む NDK。r28 以上で .so が 16 KB ページに揃う
    const val ndk_version = "29.0.14206865"
    // Rust コアを組む CPU。app の abiFilters もこれを使う（片方だけ変えると .so が見つからず落ちる）
    val rust_abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
}

object AppVersions {
    const val version_name = "6.0.2"
    const val version_code = 410021
}

object Versions {
    const val androidX = "1.11.0"
    const val appCompat = "1.8.0"
    const val activityX = "1.13.0"
    const val androidKTX = "1.18.0"
    const val fragmentKtx = "1.9.1"
    const val recyclerView = "1.4.0"
    const val androidxRoom = "2.8.5"
    const val lifeCycle = "2.11.1"
    const val material = "1.14.0"
    const val support_fix_lib = "1.2.1"
    const val support_constraint_lib = "2.2.2"
    const val documentFile = "1.1.0"
    const val print = "1.0.0"
    const val swipeRefreshLayout = "1.2.0"
    const val moshi = "1.15.2"
    const val okhttp = "4.12.0"
    const val okio = "3.18.2"
    const val kotlin = "2.4.21"  // Hilt 2.61 が読める Kotlin メタデータは 2.4 まで
    const val kotlin_coroutines = "1.11.0"
    const val junit = "4.13.2"
    const val assertk = "0.28.1"
    const val espresso = "3.3.0"
    const val testCore = "1.3.0"
    const val runner = "1.1.2"
    const val header_decor = "0.2.8"
    const val materialprogressbar = "1.6.1"
    const val mockito = "5.25.0"
    const val webkit = "1.18.0"
    const val media3 = "1.11.1"
    const val work = "2.12.0"
    const val browser = "1.9.0"
    const val flatbuffers = "25.2.10"
    const val benchmark = "1.5.0"
    const val profileinstaller = "1.4.1"
    const val tink = "1.24.0"
    const val datastore = "1.3.0"
}

object AndroidX {
    const val media3Exoplayer = "androidx.media3:media3-exoplayer:${Versions.media3}"
    const val media3Ui = "androidx.media3:media3-ui:${Versions.media3}"
    const val workRuntime = "androidx.work:work-runtime-ktx:${Versions.work}"
    const val annotations = "androidx.annotation:annotation:${Versions.androidX}"
    const val appcompat = "androidx.appcompat:appcompat:${Versions.appCompat}"
    const val design = "com.google.android.material:material:${Versions.material}"
    const val recyclerView = "androidx.recyclerview:recyclerview:${Versions.recyclerView}"
    const val constraintLayout = "androidx.constraintlayout:constraintlayout:${Versions.support_constraint_lib}"
    const val fix_preference = "androidx.preference:preference-ktx:${Versions.support_fix_lib}"
    const val KTX = "androidx.core:core-ktx:${Versions.androidKTX}"
    const val fragmentKtx = "androidx.fragment:fragment-ktx:${Versions.fragmentKtx}"
    const val activty = "androidx.activity:activity:${Versions.activityX}"
    const val room = "androidx.room:room-runtime:${Versions.androidxRoom}"
    const val roomKtx = "androidx.room:room-ktx:${Versions.androidxRoom}"
    const val roomCompiler = "androidx.room:room-compiler:${Versions.androidxRoom}"
    const val documentFile = "androidx.documentfile:documentfile:${Versions.documentFile}"
    const val swipeRefreshLayout = "androidx.swiperefreshlayout:swiperefreshlayout:${Versions.swipeRefreshLayout}"
    const val lifecycle = "androidx.lifecycle:lifecycle-common-java8:${Versions.lifeCycle}"
    const val print = "androidx.print:print:${Versions.print}"
    const val webkit = "androidx.webkit:webkit:${Versions.webkit}"
    const val browser = "androidx.browser:browser:${Versions.browser}"
}

object Libs {
    //androidx libraries
    const val support_annotations = AndroidX.annotations
    const val support_appcompat_v7 = AndroidX.appcompat
    const val support_design = AndroidX.design
    const val support_recyclerview = AndroidX.recyclerView
    const val support_constraint_layout = AndroidX.constraintLayout
    const val support_fix_preference = AndroidX.fix_preference
    const val androidKTX = AndroidX.KTX

    //JSON
    const val moshi = "com.squareup.moshi:moshi:${Versions.moshi}"
    const val moshiCodeGen = "com.squareup.moshi:moshi-kotlin-codegen:${Versions.moshi}"
    const val okio = "com.squareup.okio:okio:${Versions.okio}"

    //Kotlin
    const val kotlin_stdlib = "org.jetbrains.kotlin:kotlin-stdlib:${Versions.kotlin}"
    const val kotlin_coroutines = "org.jetbrains.kotlinx:kotlinx-coroutines-core:${Versions.kotlin_coroutines}"
    const val kotlin_coroutines_android = "org.jetbrains.kotlinx:kotlinx-coroutines-android:${Versions.kotlin_coroutines}"


    //Test
    const val junit = "junit:junit:${Versions.junit}"
    const val espressoCore = "androidx.test.espresso:espresso-core:${Versions.espresso}"
    const val androidTestCore = "androidx.test:core:${Versions.testCore}"
    const val androidRunner = "androidx.test.ext:junit:${Versions.runner}"
    const val assertk = "com.willowtreeapps.assertk:assertk-jvm:${Versions.assertk}"
    const val mockito = "org.mockito:mockito-core:${Versions.mockito}"

    //Other
    const val okhttp = "com.squareup.okhttp3:okhttp:${Versions.okhttp}"
    const val mockwebserver = "com.squareup.okhttp3:mockwebserver:${Versions.okhttp}"
    const val header_decor = "ca.barrenechea.header-decor:header-decor:${Versions.header_decor}"
    const val materialProgressBar = "me.zhanghai.android.materialprogressbar:library:${Versions.materialprogressbar}"
    // Rust コアとの「まとまったデータ」の受け渡し（rust の flatbuffers・flatc と同じ版。作ったコードは core-rust の org.biwa.core.fb）
    const val flatbuffers = "com.google.flatbuffers:flatbuffers-java:${Versions.flatbuffers}"
    const val tink = "com.google.crypto.tink:tink-android:${Versions.tink}"
    const val datastorePreferences = "androidx.datastore:datastore-preferences:${Versions.datastore}"
}

/** 速さの測定と起動の下ごしらえ（:benchmark）用 */
object Bench {
    const val macro = "androidx.benchmark:benchmark-macro-junit4:${Versions.benchmark}"
    const val profileinstaller = "androidx.profileinstaller:profileinstaller:${Versions.profileinstaller}"
    const val extJunit = "androidx.test.ext:junit:1.3.0"
    const val uiautomator = "androidx.test.uiautomator:uiautomator:2.3.0"
}

/** 実機テスト（app/src/androidTest/java/org/biwa/devicetest）用 */
object DeviceTest {
    const val runner = "androidx.test:runner:1.6.2"
    const val rules = "androidx.test:rules:1.6.1"
    const val core = "androidx.test:core:1.6.1"
    const val extJunit = "androidx.test.ext:junit:1.2.1"
    const val uiautomator = "androidx.test.uiautomator:uiautomator:2.3.0"
}

object BuildPlugins {
    const val kotlin_plugin = "org.jetbrains.kotlin:kotlin-gradle-plugin:${Versions.kotlin}"
    // 起動の下ごしらえ（Baseline Profile・Startup Profile）を :benchmark で作って app に入れる
    const val baselineprofile_plugin = "androidx.benchmark:benchmark-baseline-profile-gradle-plugin:${Versions.benchmark}"
}

object Dagger {
    private const val hiltVersion = "2.61"

    const val hiltPlugin = "com.google.dagger:hilt-android-gradle-plugin:$hiltVersion"
    const val hilt = "com.google.dagger:hilt-android:$hiltVersion"
    const val hiltCompiler = "com.google.dagger:hilt-compiler:$hiltVersion"
}
