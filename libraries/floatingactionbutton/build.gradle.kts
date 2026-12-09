// Clans の FloatingActionButton 1.6.4 を取り込んだもの
plugins {
    id("com.android.library")
}

android {
    namespace = "com.github.clans.fab"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    compileSdk = Build.compile_sdk_version

    defaultConfig {
        minSdk = Build.min_sdk_version
    }
}

dependencies {
    implementation(AndroidX.appcompat)
    implementation(AndroidX.design)
}
