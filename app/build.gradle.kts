import java.util.Properties

plugins {
    id("com.android.application")
}

// Framework Views only, to keep RAM and APK size minimal; the one library is Media3 ExoPlayer for the built-in
// film player (the TV's own MediaPlayer can't pick sound and subtitle tracks by language reliably).
android {
    namespace = "dev.koolest"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.ouswis.glasstv" // fixed forever: changing it breaks updates over existing installs
        minSdk = 26
        targetSdk = 36
        // One counter for every build, preview or official: the release workflow passes its run number, so each
        // new APK installs over any earlier one. Local builds stay at 1.
        versionCode = System.getenv("OUSWIS_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "1.0.2"
    }

    // Release key lives outside the repo; keystore.properties (git-ignored) points at it. Without that file
    // (a fresh clone) release builds fall back to the debug key, so anyone can still build and sideload.
    // In GitHub Actions the same key comes from the repository secrets (see .github/workflows/release.yml), through
    // these environment variables; every release and preview is signed with it, so each installs over the last.
    val keys = rootProject.file("keystore.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
        ?: System.getenv("OUSWIS_KEYSTORE")?.takeIf { it.isNotBlank() && file(it).exists() }?.let { path ->
            Properties().apply {
                setProperty("storeFile", path)
                setProperty("storePassword", System.getenv("OUSWIS_STORE_PASSWORD"))
                setProperty("keyAlias", System.getenv("OUSWIS_KEY_ALIAS"))
                setProperty("keyPassword", System.getenv("OUSWIS_KEY_PASSWORD"))
            }
        }
    signingConfigs {
        if (keys != null) create("release") {
            storeFile = file(keys.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
        }
    }

    // sideload: the GitHub APK, with the adb shortcuts (src/sideload). play: for Google Play, without them.
    flavorDimensions += "store"
    productFlavors {
        create("sideload") { dimension = "store" }
        create("play") { dimension = "store" }
    }

    // Every language in every install: the in-app language setting can pick one the TV itself isn't set to.
    bundle {
        language { enableSplit = false }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's own org.json is a stub in unit tests (Kooora's page data)
}
