plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.parejaplay"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.parejaplay"
        minSdk = 31
        targetSdk = 35
        versionCode = 41
        versionName = "4.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    buildTypes {
        // APK "liviano": R8 reduce código y recursos. Se firma con la llave de debug para poder instalarlo directo.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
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
