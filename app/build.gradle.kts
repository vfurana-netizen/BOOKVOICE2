plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ru.bookvoice.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.bookvoice.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 40
        versionName = "0.18.2"
    }

    signingConfigs {
        create("release") {
            val storePath = System.getenv("BOOKVOICE_KEYSTORE_PATH")
            storeFile = if (storePath.isNullOrBlank()) file("missing-release-keystore.jks") else file(storePath)
            storePassword = System.getenv("BOOKVOICE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("BOOKVOICE_KEY_ALIAS")
            keyPassword = System.getenv("BOOKVOICE_KEY_PASSWORD")
        }
    }

    buildTypes {
        getByName("debug") {
            // When the persistent key is available, use it for both APK variants.
            // This prevents signature mismatches between debug and release installs.
            if (!System.getenv("BOOKVOICE_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "**/libc++_shared.so"
        }
    }
}

dependencies {
    implementation(files("libs/sherpa_onnx-release.aar"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.preference:preference:1.2.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    testImplementation("junit:junit:4.13.2")
}
