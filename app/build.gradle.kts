plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "pk.wsnex.fooddesk"
    compileSdk = 34

    defaultConfig {
        applicationId = "pk.wsnex.fooddesk"
        minSdk = 24
        targetSdk = 34
        versionCode = 11100
        versionName = "1.11.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // signed afterwards with the private key kept off GitHub
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
