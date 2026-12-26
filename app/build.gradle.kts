plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.mb26.kurir.companion"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.mb26.kurir.companion"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = providers.gradleProperty("appVersion").get()
    }

    // Release signing comes from CI secrets only (KC_KEYSTORE_FILE / KC_KEYSTORE_PASSWORD).
    // Without them the release APK is built unsigned, so forks and pull requests still compile.
    val keystoreFile = System.getenv("KC_KEYSTORE_FILE")?.let { file(it) }
    val keystorePassword = System.getenv("KC_KEYSTORE_PASSWORD")
    val canSign = keystoreFile != null && keystoreFile.exists() && !keystorePassword.isNullOrEmpty()
    if (canSign) {
        signingConfigs {
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = System.getenv("KC_KEY_ALIAS") ?: "kurir"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (canSign) signingConfig = signingConfigs.getByName("release")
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
        compose = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}
