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
        versionCode = 11300
        versionName = "1.13.0"
    }

    buildTypes {
        release {
            // app code shrunk + names scrambled (R8); signed afterwards with the private key kept off GitHub
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging {
        // the FoodDesk server (Node.js) runs as a program, so its files must be unpacked on the phone
        jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" }
    }
    defaultConfig {
        val abis = (project.findProperty("abis") as String?) ?: "arm64-v8a,armeabi-v7a,x86_64"
        ndk { abiFilters += abis.split(",") }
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
