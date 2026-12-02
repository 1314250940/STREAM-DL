plugins {
    id("com.android.application")
}

android {
    namespace = "com.a1234.streamdl"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.a1234.streamdl"
        minSdk = 29
        targetSdk = 37
        versionCode = 65
        versionName = "0.6.5"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("streamdl-release.jks")
            storePassword = "streamdl2026"
            keyAlias = "streamdl"
            keyPassword = "streamdl2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 关键：安装时把 assets/引擎 解压到可执行位置
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
}
