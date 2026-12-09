import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.arpit.airajarvis"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.arpit.airajarvis"
        minSdk = 26
        targetSdk = 34
        versionCode = 19
        versionName = "2.4.1"
    }

    buildFeatures {
        buildConfig = true
    }

    flavorDimensions += "mode"
    productFlavors {
        create("store") {
            dimension = "mode"
            buildConfigField("boolean", "IS_STORE_BUILD", "true")
        }
        create("direct") {
            dimension = "mode"
            buildConfigField("boolean", "IS_STORE_BUILD", "false")
        }
    }

    signingConfigs {
        create("release") {
            val ks = File(rootDir, "aira-release.jks")
            if (ks.exists() && !System.getenv("AIRA_KEYSTORE_PASS").isNullOrBlank()) {
                storeFile = ks
                storePassword = System.getenv("AIRA_KEYSTORE_PASS")
                keyAlias = System.getenv("AIRA_KEY_ALIAS") ?: "aira"
                keyPassword = System.getenv("AIRA_KEY_PASS") ?: System.getenv("AIRA_KEYSTORE_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val ks = File(rootDir, "aira-release.jks")
            signingConfig = if (ks.exists() && !System.getenv("AIRA_KEYSTORE_PASS").isNullOrBlank()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("ai.picovoice:porcupine-android:3.0.2")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
