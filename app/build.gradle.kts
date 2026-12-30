plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firma de producción: solo se usa si el workflow recibe la llave (secretos de GitHub). Si no, se firma con la llave de pruebas.
val prodKeystore: String? = System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotEmpty() && File(it).exists() }

android {
    namespace = "com.parejaplay"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.parejaplay"
        minSdk = 31
        targetSdk = 35
        versionCode = 52
        versionName = "5.1.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    signingConfigs {
        create("production") {
            if (prodKeystore != null) {
                storeFile = File(prodKeystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        // APK liviano: R8 reduce código y recursos.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (prodKeystore != null) signingConfigs.getByName("production") else signingConfigs.getByName("debug")
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("io.getstream:stream-webrtc-android:1.1.1")
}
