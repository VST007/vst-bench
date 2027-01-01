plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vst.bench"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vst.bench"
        minSdk = 33
        targetSdk = 36
        versionCode = 29
        // The pretend update inside a test build, one version higher (-PtestUpdate, see android.yml). So the next version needs versionCode + 2.
        if (project.hasProperty("testUpdate")) versionCode = versionCode!! + 1
        versionName = "0.9.11"
        manifestPlaceholders["label"] = "VST Bench"
        manifestPlaceholders["cleartext"] = "false"
        // Where a release looks for a newer version: a file on the newest published release (release.yml).
        buildConfigField("String", "UPDATE_URL", "\"https://github.com/VST007/vst-bench/releases/latest/download/app.json\"")

        // Does the app install its own update, or does the browser download it? See gradle.properties.
        buildConfigField("boolean", "IN_APP_UPDATE", "${property("inAppUpdate")}")

        // The list of phones that other people tested. A release reads it from their own repo.
        buildConfigField("String", "PHONES_URL", "\"https://raw.githubusercontent.com/VST007/vst-bench-phones/main/phones.json\"")

        // VST's helper on Cloudflare, which puts a sent result on GitHub (helper/worker.js). See gradle.properties.
        buildConfigField("String", "SEND_URL", "\"${property("helper")}/send\"")

        ndk { abiFilters += listOf("arm64-v8a", "x86_64") } // x86_64 is only for the emulator
        externalNativeBuild {
            // The CPU jobs are always built at full speed, also in a test APK.
            cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON") }
        }
    }

    // The fixed debug key, so a new APK installs over the old one and keeps its log. Not a secret, never for a release.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // The real key is never in the repo: ci/signed.sh passes it in from GitHub's secrets.
        // Without it, the release build still compiles but stays unsigned.
        val releaseKey = System.getenv("RELEASE_KEYSTORE")
        if (!releaseKey.isNullOrEmpty()) create("release") {
            storeFile = file(releaseKey)
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            keyAlias = "vst-bench"
            keyPassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
        }
    }

    buildFeatures { buildConfig = true }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // A separate app, "VST Bench Test", so test and real versions install side by side.
            applicationIdSuffix = ".debug"
            manifestPlaceholders["label"] = "VST Bench Test"
            manifestPlaceholders["cleartext"] = "true" // only for the copy of the helper next to the emulated phone (ci/smoke.py)
            // A test build only knows the pretend update that android.yml puts inside it.
            buildConfigField("String", "UPDATE_URL", "\"asset:update/app.json\"")
            // The list of phones is the real one, unless there are example phones inside. Reading it changes nothing.
            if (file("src/debug/assets/update/phones.json").exists()) buildConfigField("String", "PHONES_URL", "\"asset:update/phones.json\"")
            // The helper checks everything as always, but never makes a result from a test build public.
            buildConfigField("String", "SEND_URL", "\"${property("helper")}/test\"")
            if (project.hasProperty("testUpdate")) versionNameSuffix = "-updated"
        }
    }

    sourceSets {
        // What's new in every version, for the About page.
        getByName("main").assets.srcDirs("src/main/assets", "../release-notes")
        if (property("inAppUpdate") == "true") for (type in listOf("debug", "release")) getByName(type).manifest.srcFile("src/inapp/AndroidManifest.xml")
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core:1.15.0") // only for sharing the exported file

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

tasks.withType<Test>().configureEach {
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
