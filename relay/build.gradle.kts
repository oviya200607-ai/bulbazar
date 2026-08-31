plugins {
    id("com.android.application")
}

android {
    namespace = "org.itantra.relay"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.itantra.relay"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0-firmware-reference"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.register<Copy>("packageFirmwareReference") {
    dependsOn("assembleDebug")
    from(layout.buildDirectory.file("outputs/apk/debug/relay-debug.apk"))
    into(rootProject.layout.projectDirectory.dir("firmware-reference"))
    rename { "ITantraRelay.apk" }
}
