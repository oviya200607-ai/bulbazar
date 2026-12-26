plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersionName = "0.28.6"

android {
    namespace = "org.itantra.app"
    compileSdk = 35
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "org.itantra.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 72
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        // Competition phones are arm64; x86 is retained for the bundled API-26 emulator.
        ndk.abiFilters += setOf("arm64-v8a", "x86", "armeabi-v7a")
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            buildConfigField("boolean", "EMBEDDED_OFFLINE_PACKS", "false")
        }
        release {
            isMinifyEnabled = true
            buildConfigField("boolean", "EMBEDDED_OFFLINE_PACKS", "false")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("complete") {
            initWith(getByName("debug"))
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            versionNameSuffix = "-complete"
            matchingFallbacks += listOf("debug")
            buildConfigField("boolean", "EMBEDDED_OFFLINE_PACKS", "true")
        }
        create("compact") {
            initWith(getByName("debug"))
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            versionNameSuffix = "-compact"
            applicationIdSuffix = ".compact"
            matchingFallbacks += listOf("debug")
            buildConfigField("boolean", "EMBEDDED_OFFLINE_PACKS", "false")
            buildConfigField("boolean", "COMPACT_EDITION", "true")
            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
            }
        }
    }

    sourceSets.getByName("complete") {
        // The large, git-ignored caches are included only in the mentor-demo APK.
        // Their filenames are mapped to their runtime locations by the embedded manifest.
        assets.srcDir(rootProject.file(".model-packs"))
        assets.srcDir(rootProject.file(".voice-model-packs"))
    }

    sourceSets.getByName("compact") {
        res.srcDir("src/compact/res")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions.jvmTarget = "17"
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    buildFeatures.compose = true
    buildFeatures.buildConfig = true
    packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    androidResources.noCompress += listOf("onnx", "data", "txt", "bin")
}

androidComponents {
    onVariants(selector().withBuildType("complete")) { variant ->
        variant.packaging.jniLibs.excludes.add("**/x86/**")
    }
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
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    // This repack keeps sherpa's JNI but shares the official ORT core below.
    implementation(files("libs/sherpa-onnx-1.13.6-no-ort.aar"))
    implementation(files("libs/vosk-android-0.3.75.aar"))
    implementation("ai.djl:api:0.33.0") { exclude(group = "net.java.dev.jna", module = "jna") }
    implementation("ai.djl.huggingface:tokenizers:0.33.0") { exclude(group = "net.java.dev.jna", module = "jna") }
    implementation("ai.djl.android:tokenizer-native:0.33.0") { exclude(group = "net.java.dev.jna", module = "jna") }

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}

tasks.register<Copy>("packageNamedDebug") {
    dependsOn("assembleDebug")
    from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
    into(rootProject.layout.projectDirectory.dir("artifacts"))
    rename { "iTantra-v$appVersionName-six-language-offline-debug.apk" }
}

val requiredCompleteOfflineAssets = listOf(
    ".model-packs/indictrans2-en-indic-int8/encoder_model.onnx",
    ".model-packs/indictrans2-en-indic-int8/encoder_model.onnx.data",
    ".model-packs/indictrans2-en-indic-int8/decoder_model.onnx",
    ".model-packs/indictrans2-en-indic-int8/decoder_shared.onnx.data",
    ".model-packs/indictrans2-en-indic-int8/decoder_with_past_model.onnx",
    ".model-packs/indictrans2-en-indic-int8/tokenizer_src.json",
    ".model-packs/indictrans2-en-indic-int8/tokenizer_tgt.json",
    ".model-packs/indictrans2-indic-en-int8/encoder_model.onnx",
    ".model-packs/indictrans2-indic-en-int8/encoder_model.onnx.data",
    ".model-packs/indictrans2-indic-en-int8/decoder_model.onnx",
    ".model-packs/indictrans2-indic-en-int8/decoder_shared.onnx.data",
    ".model-packs/indictrans2-indic-en-int8/decoder_with_past_model.onnx",
    ".model-packs/indictrans2-indic-en-int8/tokenizer_src.json",
    ".model-packs/indictrans2-indic-en-int8/tokenizer_tgt.json",
    ".voice-model-packs/en_US-lessac-medium.onnx",
    ".voice-model-packs/en_tokens.txt",
    ".voice-model-packs/hi_IN-priyamvada-medium.onnx",
    ".voice-model-packs/hi_tokens.txt",
    ".voice-model-packs/vits-rasa-13.onnx",
    ".voice-model-packs/rasa_tokens.txt",
    ".voice-model-packs/manifests/en-pack.json",
    ".voice-model-packs/manifests/hi-pack.json",
    ".voice-model-packs/manifests/kn-pack.json",
    ".voice-model-packs/manifests/ml-pack.json",
    ".voice-model-packs/manifests/ta-pack.json",
    ".voice-model-packs/manifests/te-pack.json",
    ".model-packs/indicconformer-600m-int8/nemo128.onnx",
    ".model-packs/indicconformer-600m-int8/encoder.android.onnx",
    ".model-packs/indicconformer-600m-int8/Constant_1970_attr__value",
    ".model-packs/indicconformer-600m-int8/ctc_decoder.onnx",
    ".model-packs/indicconformer-600m-int8/vocab.json",
).map(rootProject::file)

val verifyCompleteOfflineAssets by tasks.registering {
    inputs.files(requiredCompleteOfflineAssets)
    doLast {
        val missing = requiredCompleteOfflineAssets.filterNot { it.isFile }
        check(missing.isEmpty()) {
            "Complete demo build is missing offline assets:\n${missing.joinToString("\n") { it.absolutePath }}"
        }
    }
}

tasks.matching { it.name == "mergeCompleteAssets" }.configureEach {
    dependsOn(verifyCompleteOfflineAssets)
}

tasks.matching { it.name == "mergeCompactAssets" }.configureEach {
    (this as? org.gradle.api.tasks.util.PatternFilterable)?.apply {
        exclude("**/sherpa-onnx-whisper-small/**")
    }
}

tasks.register<Copy>("packageNamedComplete") {
    dependsOn("assembleComplete")
    from(layout.buildDirectory.file("outputs/apk/complete/app-complete.apk"))
    into(rootProject.layout.projectDirectory.dir("artifacts"))
    rename { "iTantra-v$appVersionName-complete-offline-demo.apk" }
}

tasks.register<Copy>("packageNamedCompact") {
    dependsOn("assembleCompact")
    from(layout.buildDirectory.file("outputs/apk/compact/app-compact.apk"))
    into(rootProject.layout.projectDirectory.dir("artifacts"))
    rename { "iTantra-v$appVersionName-compact-int4-demo.apk" }
}
