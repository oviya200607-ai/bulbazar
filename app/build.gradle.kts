plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.itantra.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.itantra.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 54
        versionName = "0.24.13"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        // Competition phones are arm64; x86 is retained for the bundled API-26 emulator.
        ndk.abiFilters += setOf("arm64-v8a", "x86")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions.jvmTarget = "17"
    buildFeatures.compose = true
    buildFeatures.buildConfig = true
    packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    androidResources.noCompress += listOf("onnx", "txt")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    // This repack keeps sherpa's JNI but shares the official ORT core below.
    implementation(files("libs/sherpa-onnx-1.13.6-no-ort.aar"))
    implementation("ai.djl:api:0.33.0") { exclude(group = "net.java.dev.jna", module = "jna") }
    implementation("ai.djl.huggingface:tokenizers:0.33.0") { exclude(group = "net.java.dev.jna", module = "jna") }
    implementation("ai.djl.android:tokenizer-native:0.33.0") { exclude(group = "net.java.dev.jna", module = "jna") }

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

tasks.register<Copy>("packageNamedDebug") {
    dependsOn("assembleDebug")
    from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
    into(rootProject.layout.projectDirectory.dir("artifacts"))
    rename { "iTantra-v0.24.11-multi-peer-group-owner-debug.apk" }
}
