// MangaFlow Liquid — the Lite feature set with the LiquidDroid glass chrome
// (dock + switches). A separate build from the main app: it reuses the main
// sources/resources from ../android but has its own toolchain (AGP 9,
// Kotlin/Compose 2.4, compileSdk 37.1, minSdk 31, arm64-v8a only), so the
// standard/lite builds are untouched.
plugins {
    id("com.android.application") version "9.4.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

android {
    namespace = "com.mangaflow.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.mangaflow.app.liquid"
        minSdk = 31
        targetSdk = 37
        versionCode = 2
        versionName = "2.0"
        multiDexEnabled = true
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    flavorDimensions += "edition"
    productFlavors {
        // "glass" carries the LiquidDroid overlays (AMOLED dark res restyled
        // for the floating glass dock) and keeps the Lite gating on so the
        // feature set matches MangaFlow Lite exactly.
        create("glass") {
            dimension = "edition"
            resValue("bool", "mihon_enabled", "false")
            resValue("bool", "lite_enabled", "true")
            resValue("bool", "liquid_enabled", "true")
        }
    }

    sourceSets {
        getByName("main") {
            // Shared code and resources live in the main app project; only the
            // liquid chrome (src/main/java below) and the glass res overlay
            // (src/glass/res) are local to this build. AGP 9's built-in Kotlin
            // does NOT mirror java source dirs, so both go into the kotlin
            // source set as well.
            java.directories.addAll(
                listOf("../android/app/src/main/java", "src/main/java")
            )
            kotlin.directories.addAll(
                listOf("../android/app/src/main/java", "src/main/java")
            )
            res.directories.add("../android/app/src/main/res")
            assets.directories.add("../android/app/src/lite/assets")
            manifest.srcFile("../android/app/src/main/AndroidManifest.xml")
        }
    }

    // AGP 9 turns flavor resValues off by default; the glass flavor uses
    // them for the lite/mihon/liquid gating booleans.
    buildFeatures {
        compose = true
        resValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/*.version",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/INDEX.LIST"
            )
        }
    }

    lint { abortOnError = false }
}

dependencies {
    // LiquidDroid glass components (LiquidDock, LiquidSwitch, ...).
    implementation(liquiddroid.compose)
    implementation("androidx.activity:activity-compose:1.13.0")
    // The bundled parser jar with kotlin/kotlinx-coroutines/androidx classes
    // stripped: Compose provides those from Maven, and the fat-jar copies
    // would collide with them at dex time.
    implementation(files("libs/nyora-helper-liquid.jar"))
    // The parser helper serializes JSON with kotlinx.serialization; supply
    // it from Maven so it matches the version Compose/AndroidX already pull
    // instead of duplicating the bundled copy.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}
