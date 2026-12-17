import java.util.Properties
import org.gradle.api.GradleException

plugins {
    id("com.android.application")
}

dependencies {
    // Shizuku is the one approved third-party library: optional, user-granted shell control.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}

/**
 * Release signing key: from keystore.properties (see keystore.properties.example; never
 * committed) or, in CI, from PHONE_SERVER_KEYSTORE* environment variables (the older
 * PHONESERVER_* names still work). Without either, release builds use the debug key, which
 * is fine for local testing but can't update an install signed with the real key.
 */
val releaseKey: Map<String, String>? = run {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        val p = Properties().apply {
            file.inputStream().use { this@apply.load(it) }
        }
        p.stringPropertyNames().associateWith { p.getProperty(it) }
    } else {
        val env = System.getenv()
        (env["PHONE_SERVER_KEYSTORE"] ?: env["PHONESERVER_KEYSTORE"])?.let { path ->
            mapOf(
                "storeFile" to path,
                "storePassword" to (env["PHONE_SERVER_KEYSTORE_PASSWORD"] ?: env["PHONESERVER_KEYSTORE_PASSWORD"]).orEmpty(),
                "keyAlias" to (env["PHONE_SERVER_KEY_ALIAS"] ?: env["PHONESERVER_KEY_ALIAS"]).orEmpty(),
                "keyPassword" to (env["PHONE_SERVER_KEY_PASSWORD"] ?: env["PHONESERVER_KEY_PASSWORD"]).orEmpty(),
            )
        }
    }
}

// Signing fingerprint baked into BuildConfig so the app can detect a mismatched key.
// Resolved here because escaped quotes are not valid inside a Kotlin string template.
val signingFingerprint: String = System.getenv("SIGNING_FINGERPRINT").orEmpty()

// versionProps at top level (outside android {}) - single source of truth for version
val versionProps = Properties().apply {
    val versionFile = rootProject.file("version.properties")
    if (!versionFile.exists()) {
        throw GradleException("version.properties not found at ${versionFile.absolutePath}")
    }
    load(versionFile.inputStream())
}

android {
    namespace = "dev.phoneserver"
    compileSdk = 36

    defaultConfig {
        // Hardware checks can run beside the release install without replacing its data.
        applicationId = if (providers.gradleProperty("cameraTest").orNull == "true") "dev.phoneserver.cameratest" else "dev.phoneserver"
        minSdk = 29
        targetSdk = 36
        // From 0.9.6.1 the code is the version times 10 (0.9.6.9 = 9069, 0.9.7 = 9070), so a point release never blocks the next one.
        versionCode = versionProps.getProperty("VERSION_CODE").toInt()
        versionName = versionProps.getProperty("VERSION_NAME")
        testInstrumentationRunner = "dev.phoneserver.CameraHardwareTest"
    }

    signingConfigs {
        releaseKey?.let { key ->
            create("release") {
                storeFile = file(key.getValue("storeFile"))
                storePassword = key.getValue("storePassword")
                keyAlias = key.getValue("keyAlias")
                keyPassword = key.getValue("keyPassword")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // Editions: the same app in a minimal core (Lite) and the full set (Full). They share the
    // package name and version, so switching edition replaces the app and keeps its data.
    flavorDimensions += "edition"
    productFlavors {
        create("lite") {
            dimension = "edition"
            buildConfigField("boolean", "LITE", "true")
        }
        create("full") {
            dimension = "edition"
            buildConfigField("boolean", "LITE", "false")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (System.getenv("CI_UNSIGNED") == "true") null
                else signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            buildConfigField(
                "String",
                "EXPECTED_SIGNING_SHA256",
                "\"$signingFingerprint\""
            )
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        jniLibs {
            // The daemons are executables disguised as lib*.so. They must be extracted to
            // nativeLibraryDir (the only exec-allowed location for targetSdk >= 29) and left unstripped.
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}