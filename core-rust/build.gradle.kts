/*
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

// Rust コア（rust/ の biwa-ffi → libbiwa_core.so）を Android ライブラリとして包むモジュール。
//
// ビルドの流れ:
//   1. cargoNdkBuild   : cargo-ndk で各 CPU 向けの libbiwa_core.so を作る（16 KB 整列は rust/.cargo/config.toml）
//   2. uniffiBindings  : PC 向けにも1回組み、そこから Kotlin の呼び出しコードを uniffi-bindgen で作る
//                        （Android 向けの .so は strip 済みで UniFFI の目印が残らないため）
// 必要な道具: rustup の Android ターゲット 3つ、cargo-ndk（cargo install cargo-ndk）

import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    id("com.android.library")
}

android {
    namespace = "org.biwa.core"
    compileSdk = Build.compile_sdk_version
    ndkVersion = Build.ndk_version

    defaultConfig {
        minSdk = Build.min_sdk_version
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// ---- Rust のビルド ----

/** cargo の場所。PATH に無くても rustup の既定の場所を見る。 */
val cargoExe: String = run {
    val exe = if (System.getProperty("os.name").startsWith("Windows")) "cargo.exe" else "cargo"
    val home = File(System.getProperty("user.home"), ".cargo/bin/$exe")
    if (home.isFile) home.absolutePath else "cargo"
}
val rustRoot: Directory = rootProject.layout.projectDirectory.dir("rust")
val rustSources: FileTree = rustRoot.asFileTree.matching {
    include("Cargo.toml", "Cargo.lock", ".cargo/config.toml", "crates/**", "tools/**")
    exclude("**/target/**")
}

abstract class CargoNdkBuild @Inject constructor(private val execOps: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val minApi: Property<Int>
    @get:Input abstract val cargo: Property<String>
    @get:Input abstract val ndkPath: Property<String>
    @get:Internal abstract val rustDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val args = mutableListOf("ndk", "-P", minApi.get().toString())
        abis.get().forEach { args += listOf("-t", it) }
        args += listOf("-o", out.absolutePath, "build", "-p", "biwa-ffi", "--release", "--locked")
        execOps.exec {
            workingDir = rustDir.get().asFile
            executable = cargo.get()
            args(args)
            environment("ANDROID_NDK_HOME", ndkPath.get())
            environment("ANDROID_NDK_ROOT", ndkPath.get())
        }
    }
}

abstract class UniffiBindgen @Inject constructor(private val execOps: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input abstract val cargo: Property<String>
    @get:Internal abstract val rustDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = rustDir.get().asFile
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        execOps.exec {
            workingDir = root
            executable = cargo.get()
            args("build", "-p", "biwa-ffi", "--locked")
        }
        val os = System.getProperty("os.name")
        val libName = when {
            os.startsWith("Windows") -> "biwa_core.dll"
            os.startsWith("Mac") -> "libbiwa_core.dylib"
            else -> "libbiwa_core.so"
        }
        execOps.exec {
            workingDir = root
            executable = cargo.get()
            args(
                "run", "-q", "-p", "uniffi-bindgen", "--locked", "--",
                "generate", "--library", File(root, "target/debug/$libName").absolutePath,
                "--language", "kotlin", "--no-format", "--out-dir", out.absolutePath,
            )
        }
    }
}

val androidComponents = extensions.getByType(LibraryAndroidComponentsExtension::class.java)

val cargoNdkBuild = tasks.register<CargoNdkBuild>("cargoNdkBuild") {
    group = "rust"
    description = "libbiwa_core.so を各 CPU 向けに組む"
    sources.from(rustSources)
    abis.set(Build.rust_abis)
    minApi.set(Build.min_sdk_version)
    cargo.set(cargoExe)
    ndkPath.set(androidComponents.sdkComponents.ndkDirectory.map { it.asFile.absolutePath })
    rustDir.set(rustRoot)
    outputDir.set(layout.buildDirectory.dir("rust/jniLibs"))
}

val uniffiBindings = tasks.register<UniffiBindgen>("uniffiBindings") {
    group = "rust"
    description = "Rust コアの Kotlin 呼び出しコードを作る"
    sources.from(rustSources)
    cargo.set(cargoExe)
    rustDir.set(rustRoot)
    outputDir.set(layout.buildDirectory.dir("generated/source/uniffi"))
}

androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdkBuild, CargoNdkBuild::outputDir)
    variant.sources.kotlin?.addGeneratedSourceDirectory(uniffiBindings, UniffiBindgen::outputDir)
}

// ---- rustls-platform-verifier の Kotlin 部品（版は Cargo.lock の rustls-platform-verifier-android に合わせる）----

val rustlsPlatformVerifierVersion: Provider<String> =
    providers.fileContents(rustRoot.file("Cargo.lock")).asText.map { lock ->
        val lines = lock.lines()
        val idx = lines.indexOfFirst { it.trim() == "name = \"rustls-platform-verifier-android\"" }
        require(idx >= 0) { "rustls-platform-verifier-android not found in rust/Cargo.lock" }
        lines.drop(idx + 1).first { it.trimStart().startsWith("version = ") }
            .substringAfter('"').substringBefore('"')
    }

dependencies {
    api(Libs.jna)
    implementation(Libs.kotlin_coroutines)
    implementation(Libs.kotlin_coroutines_android)
    implementation(Libs.tink)
    implementation(Libs.datastorePreferences)
    addProvider("implementation", rustlsPlatformVerifierVersion.map { "org.rustls:rustls-platform-verifier:$it" })

    // 計器テストは新しい androidx.test を使う（Libs の古い版は Android 12 以降の exported 必須に未対応）
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
}
