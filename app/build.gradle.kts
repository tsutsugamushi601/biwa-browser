/*
 * Copyright (C) 2017-2021 Hazuki
 * Copyright (C) 2026 Biwa Browser contributors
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

import java.util.Properties
import java.text.SimpleDateFormat
import java.util.Date

plugins {
    id("com.android.application")
    id("com.android.legacy-kapt")
    id("com.google.devtools.ksp")
    id("dagger.hilt.android.plugin")
    // 起動の下ごしらえ（Baseline Profile・Startup Profile）。:benchmark が実機で作った物を release に入れる
    id("androidx.baselineprofile")
}

val gitHash: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short", "HEAD") }
        .standardOutput.asText.get().trim()
}.getOrDefault("unknown")
val buildTime: String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX").format(Date())

// リリース版の署名鍵の場所とパスワードは keystore.properties（git に入れない）に書く。無ければ署名なしで作る。
// 書く項目: storeFile（リポジトリの一番上からの相対パス）、storePassword、keyAlias、keyPassword
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

android {
    // コード上のパッケージ（R・BuildConfig の置き場所）は元のまま。端末上のアプリ ID だけ独自にする。
    namespace = "jp.hazuki.yuzubrowser"
    compileSdk = Build.compile_sdk_version
    // APK に入れる .so を AGP が削る（strip）のに NDK が要る。無いと黙って削らずに入れる（Rust の .so は Cargo で削らない）
    ndkVersion = Build.ndk_version

    defaultConfig {
        applicationId = "org.biwa.browser"
        minSdk = Build.min_sdk_version
        targetSdk = Build.target_sdk_version
        versionCode = AppVersions.version_code
        versionName = AppVersions.version_name

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Rust コア（core-rust）を組む CPU だけ入れる。JNA などが持ち込む x86・mips 等の .so は外す
        // （外さないと、その CPU の端末で libbiwa_core.so が見つからず落ちる）
        ndk { abiFilters += Build.rust_abis }
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
        resValue("string", "package_name", "org.biwa.browser")
        resValue("string", "package_build", gitHash)
        resValue("string", "package_build_time", buildTime)
    }

    signingConfigs {
        val storeFilePath: String? = keystoreProps.getProperty("storeFile")
        if (storeFilePath != null) {
            create("release") {
                storeFile = rootProject.file(storeFilePath)
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            // AAB に Rust の .so のデバッグ情報（行番号まで）を付け、Play Console で落ちた場所を読めるようにする。
            // APK に入る .so は AGP が削る（Cargo 側では削らない。rust/Cargo.toml の profile.release）
            ndk { debugSymbolLevel = "FULL" }
        }
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "package_name", "org.biwa.browser.debug")
        }
    }

    lint {
        disable += setOf("MissingTranslation", "GoogleAppIndexingWarning", "ClickableViewAccessibility")
    }

    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE", "META-INF/CHANGES", "META-INF/README.md")
        }
    }

    // Google 向けの暗号化された依存情報ブロックを APK / AAB に入れない（F-Droid 等の要件）
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        buildConfig = true
        resValues = true
        dataBinding = true
    }
}

// 配る版（release）には x86_64 の .so を入れない。x86_64 はほぼエミュレーター用で、
// libbiwa_core.so だけで約 14 MB ある。デバッグ版はエミュレーターの試験用に残す。
// x86_64 の端末でも、ARM を訳して動かす仕組みがあれば arm の .so で動く。
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.excludes.add("**/x86_64/*.so")
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    testImplementation(Libs.junit)
    // 実機テスト一式（tools/devicetest/run_device_test.py から流す）
    androidTestImplementation(DeviceTest.runner)
    androidTestImplementation(DeviceTest.rules)
    androidTestImplementation(DeviceTest.core)
    androidTestImplementation(DeviceTest.extJunit)
    androidTestImplementation(DeviceTest.uiautomator)
    androidTestImplementation(Libs.mockwebserver)
    androidTestImplementation(Libs.kotlin_coroutines)

    implementation(Libs.moshi)
    ksp(Libs.moshiCodeGen)
    implementation(Libs.okhttp)
    implementation(AndroidX.appcompat)
    implementation(AndroidX.webkit)
    implementation(AndroidX.fix_preference)
    implementation(AndroidX.room)
    implementation(AndroidX.documentFile)
    implementation(AndroidX.design)
    implementation(project(":libraries:asyncpermissions"))
    implementation(project(":browser"))
    implementation(project(":module:ui"))
    implementation(project(":legacy"))
    implementation(project(":module:core"))
    implementation(project(":module:webview"))
    implementation(project(":languages"))
    implementation(project(":module:favicon"))
    implementation(project(":module:download"))
    implementation(project(":module:adblock"))
    implementation(project(":module:bookmark"))
    implementation(project(":module:history"))
    implementation(project(":module:search"))
    implementation(project(":core-rust"))
    implementation(Libs.kotlin_stdlib)

    implementation(Dagger.hilt)
    ksp(Dagger.hiltCompiler)

    // Play 以外から入れたときも、入れた直後に起動の下ごしらえを効かせる
    implementation(Bench.profileinstaller)
    "baselineProfile"(project(":benchmark"))
}

// 速さの測定用の版（:benchmark が作る benchmarkRelease・nonMinifiedRelease）は別のアプリ ID にする。
// 端末にふだん使いの org.biwa.browser が入っていても、上書き・データ消去をしないため。
androidComponents {
    finalizeDsl { ext ->
        for (name in listOf("benchmarkRelease", "nonMinifiedRelease")) {
            ext.buildTypes.findByName(name)?.applicationIdSuffix = ".bench"
        }
    }
}

baselineProfile {
    // 作り直しは手で（tools/devicetest/run_device_test.py --suite bench-profile）。ふだんのビルドでは実機を使わない
    automaticGenerationDuringBuild = false
    // 起動に要るクラスを classes.dex の先頭に寄せる（Startup Profile）
    dexLayoutOptimization = true
}
