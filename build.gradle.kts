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

// Top-level build file where you can add configuration options common to all sub-projects/modules.

buildscript {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("com.android.tools.build:gradle:9.5.3")
        // kapt（データバインディングの注釈処理）は AGP 9 では別配布の com.android.legacy-kapt
        classpath("com.android.tools.build:gradle-kotlin:9.5.3")
        // Hilt・Room・Moshi のコード生成は KSP（kapt はデータバインディング専用に残す）
        classpath("com.google.devtools.ksp:com.google.devtools.ksp.gradle.plugin:2.3.15")
        classpath(BuildPlugins.kotlin_plugin)
        classpath(BuildPlugins.baselineprofile_plugin)
        classpath(Dagger.hiltPlugin)

        // NOTE: Do not place your application dependencies here; they belong
        // in the individual module build.gradle.kts files
    }
}

allprojects {
    repositories {
        google()
        mavenCentral()
        // MaterialScrollBar だけは JitPack にしか無い
        maven {
            url = uri("https://jitpack.io")
            content { includeGroup("com.github.turing-tech") }
        }
        // Rust の証明書検証（rustls-platform-verifier）の Kotlin 部品。版は core-rust が rust/Cargo.lock に合わせる
        maven {
            url = uri("https://github.com/rustls/rustls-platform-verifier/raw/maven-archive/android-release-support/maven/")
            content { includeGroup("org.rustls") }
        }
    }
}

// 下の部品（ui など）が上の部品（legacy など）の画像や色を参照している所があり、部品単体での資源の点検は通らない。
// アプリ全体を組み立てるときの点検（app の processReleaseResources）は残るので、部品単体の点検だけ外す。
subprojects {
    tasks.matching { Regex("verify.*Resources").matches(it.name) }.configureEach { enabled = false }
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
