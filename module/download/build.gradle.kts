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

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.parcelize")
    id("com.android.legacy-kapt")
    id("com.google.devtools.ksp")
    id("dagger.hilt.android.plugin")
}

android {
    namespace = "jp.hazuki.yuzubrowser.download"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    compileSdk = Build.compile_sdk_version

    defaultConfig {
        minSdk = Build.min_sdk_version

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        dataBinding = true
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))

    testImplementation(Libs.junit)
    testImplementation(Libs.mockwebserver)
    androidTestImplementation(Libs.espressoCore)
    androidTestImplementation(Libs.androidRunner)

    implementation(AndroidX.appcompat)
    implementation(AndroidX.recyclerView)
    implementation(AndroidX.constraintLayout)
    implementation(AndroidX.KTX)
    implementation(AndroidX.activty)
    implementation(AndroidX.documentFile)
    implementation(AndroidX.media3Exoplayer)
    implementation(AndroidX.media3Ui)

    implementation(Libs.kotlin_stdlib)
    implementation(Libs.kotlin_coroutines)
    implementation(Libs.kotlin_coroutines_android)

    implementation(project(":module:core"))
    implementation(project(":module:ui"))
    implementation(project(":languages"))
    implementation(project(":module:webview"))
    implementation(project(":libraries:asyncpermissions"))

    implementation(Libs.okhttp)
    implementation(Libs.header_decor)

    implementation(Dagger.hilt)
    ksp(Dagger.hiltCompiler)

    implementation(AndroidX.room)
    implementation(AndroidX.roomKtx)
    ksp(AndroidX.roomCompiler)
}
