plugins {
    id("com.android.application")
}

android {
    namespace = "com.sustitulos2"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.sustitulos2"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.flyfishxu:kadb:2.1.5")
}
