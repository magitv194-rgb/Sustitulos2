plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.subtitulos.live"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.subtitulos.live"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.alphacephei:vosk-android:0.3.47")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.github.k2-fsa:sherpa-onnx:v2.0.4")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.google.mlkit:translate:17.0.3")
}
