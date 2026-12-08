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
    namespace = "jp.hazuki.yuzubrowser.adblock"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    compileSdk = Build.compile_sdk_version

    defaultConfig {
        minSdk = Build.min_sdk_version

        testInstrumentationRunner = "android.support.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    buildFeatures {
        dataBinding = true
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    testImplementation(Libs.junit)
    testImplementation(Libs.assertk)
    androidTestImplementation(Libs.espressoCore)
    androidTestImplementation(Libs.androidTestCore)
    androidTestImplementation(Libs.androidRunner)
    testImplementation(Libs.mockito)

    implementation(AndroidX.appcompat)
    implementation(AndroidX.recyclerView)
    implementation(AndroidX.design)
    implementation(AndroidX.constraintLayout)
    implementation(AndroidX.activty)
    implementation(AndroidX.KTX)
    implementation(AndroidX.room)
    implementation(AndroidX.roomKtx)
    implementation(AndroidX.workRuntime)
    implementation(AndroidX.fix_preference)
    implementation(AndroidX.fragmentKtx)
    ksp(AndroidX.roomCompiler)

    implementation(Libs.kotlin_stdlib)
    implementation(Libs.kotlin_coroutines)
    implementation(Libs.kotlin_coroutines_android)

    implementation(Dagger.hilt)
    ksp(Dagger.hiltCompiler)

    implementation(project(":module:core"))
    implementation(project(":module:ui"))
    implementation(project(":core-rust"))
    implementation(project(":languages"))
    implementation(project(":libraries:floatingactionbutton"))

    implementation(Libs.okhttp)
}
