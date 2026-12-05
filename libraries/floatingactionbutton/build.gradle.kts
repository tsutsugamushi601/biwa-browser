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
    buildTypes {
        release {
            isMinifyEnabled = false
        }

        debug {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(Libs.support_appcompat_v7)
    implementation(Libs.support_design)
}
