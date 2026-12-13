import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 署名の設定：GitHub Actions では Secrets（KEYSTORE_BASE64 など）から、
// 手元では keystore/keystore.properties（リポジトリには入れない）から読む。
// 鍵が変わると上書き更新できなくなる（入れ直しが必要になる）ので、一度決めたら替えないこと。
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystoreProps.getProperty(prop)

android {
    namespace = "com.slifecore.mascot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.slifecore.mascot"
        minSdk = 26
        targetSdk = 35
        versionCode = 27
        versionName = "0.5.0"
    }

    signingConfigs {
        create("release") {
            val path = signingValue("MASCOT_KEYSTORE", "storeFile")
            if (path != null) {
                storeFile = rootProject.file(path)
                storePassword = signingValue("MASCOT_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("MASCOT_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("MASCOT_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 鍵がないときは署名なしの APK になる（そのままではインストールできない）
            if (signingValue("MASCOT_KEYSTORE", "storeFile") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
    // キャラ画像はそのまま入れる（圧縮しなおさない）
    androidResources {
        noCompress += listOf("png", "wav")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // いっしょに撮る（カメラ）
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
}
