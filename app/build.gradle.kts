plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// رقم النسخة في app/version.txt ويرتفع 0.1 مع كل تحديث.
val version = file("version.txt").readText().trim()
val (major, minor) = version.split('.').map { it.toInt() }
val keystore: String? = System.getenv("KEYSTORE_PATH")

android {
    namespace = "io.github.husseinali202022.msgbridge"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.husseinali202022.msgbridge"
        minSdk = 26
        targetSdk = 35
        versionCode = major * 10 + minor
        versionName = version
    }
    signingConfigs {
        if (!keystore.isNullOrBlank()) create("release") {
            storeFile = file(keystore)
            storeType = "pkcs12"
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { buildConfig = true }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint {
        abortOnError = true
        disable += setOf("MissingTranslation")
    }
}

dependencies { testImplementation("junit:junit:4.13.2") }
