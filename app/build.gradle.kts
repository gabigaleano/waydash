import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.recon.dash"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        // The code keeps the com.recon.dash namespace of the project it derives from.
        applicationId = "io.github.gabigaleano.waydash"
        minSdk = 26
        targetSdk = 36
        // The one number to raise for a release. Android compares the code: 0.1.0 is 100, 1.2.3 is 10203.
        versionName = "0.1.4"
        versionCode = versionName!!.split(".").map { it.toInt() }.let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val localProps = rootProject.file("local.properties")
        fun localProp(key: String): String? = if (localProps.exists()) {
            localProps.readLines().firstOrNull { it.startsWith("$key=") }?.substringAfter("=")?.trim()
        } else null
        // Google keys for local test builds only; the release type blanks both.
        buildConfigField("String", "GOOGLE_PLACES_KEY", "\"${localProp("GOOGLE_PLACES_KEY") ?: ""}\"")
        // Routes API key (live-traffic ETA). Optional; falls back to GOOGLE_PLACES_KEY when blank.
        buildConfigField("String", "GOOGLE_ROUTES_KEY", "\"${localProp("GOOGLE_ROUTES_KEY") ?: ""}\"")
        // Offline region data (routing + map + search) — see tools/region-build. Override in
        // local.properties, e.g. REGION_MANIFEST_URL=http://127.0.0.1:8765/manifest.json for a local test server.
        val manifestUrl = localProp("REGION_MANIFEST_URL")
            ?: "https://github.com/gabigaleano/waydash-maps/releases/latest/download/manifest.json"
        buildConfigField("String", "REGION_MANIFEST_URL", "\"$manifestUrl\"")

        // Where newer versions of the app are announced; UPDATE_URL in local.properties for a test server.
        val updateUrl = localProp("UPDATE_URL") ?: "https://api.github.com/repos/gabigaleano/waydash/releases/latest"
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
        // Asked when that address refuses. Its installers must be named Waydash-<version>.apk.
        val releasesPage = localProp("RELEASES_PAGE") ?: "https://github.com/gabigaleano/waydash/releases"
        buildConfigField("String", "RELEASES_PAGE", "\"$releasesPage\"")

        externalNativeBuild {
            cmake { cppFlags += "-std=c++17" }
        }
        // 64-bit ARM only: every current phone, and it keeps the APK ~1/3 the size (the Valhalla
        // .so is ~130 MB per ABI). Add "armeabi-v7a" / "x86_64" back for old phones / emulators.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Optional: DEBUG_KEYSTORE=<path> in local.properties signs debug builds with a shared debug key,
    // so builds from different PCs can update the same install. Default: ~/.android/debug.keystore.
    val debugKeystore = rootProject.file("local.properties").takeIf { it.exists() }
        ?.readLines()?.firstOrNull { it.startsWith("DEBUG_KEYSTORE=") }
        ?.substringAfter("=")?.trim()?.takeIf { it.isNotEmpty() }
    if (debugKeystore != null) {
        signingConfigs.getByName("debug") {
            storeFile = file(debugKeystore)
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    // Release signing: keystore.properties at the repo root (git-ignored, see README). Without it, or with
    // any of the four values blank, the release APK comes out unsigned and nothing else changes.
    val releaseKey = Properties().apply {
        rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }
    fun releaseKeyValue(name: String): String? = releaseKey.getProperty(name)?.takeIf { it.isNotBlank() }
    if (listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { releaseKeyValue(it) != null }) {
        signingConfigs.create("release") {
            storeFile = rootProject.file(releaseKeyValue("storeFile")!!)
            storePassword = releaseKeyValue("storePassword")
            keyAlias = releaseKeyValue("keyAlias")
            keyPassword = releaseKeyValue("keyPassword")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            // The published app does not use Google: its terms do not allow Places or Routes with a
            // non-Google map, and anyone could read the keys out of the APK.
            buildConfigField("String", "GOOGLE_PLACES_KEY", "\"\"")
            buildConfigField("String", "GOOGLE_ROUTES_KEY", "\"\"")
            isMinifyEnabled = true
            isShrinkResources = true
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

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    ndkVersion = "28.2.13676358"

    testOptions {
        unitTests.isReturnDefaultValues = true // android.util.Log etc. return defaults in JVM tests
        unitTests.isIncludeAndroidResources = true // screens drawn on the PC by Robolectric
    }
}

/** Puts the notice and license texts of the repository's root in the app, for "Acerca de". */
abstract class LegalTexts : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val texts: ConfigurableFileCollection
    @get:OutputDirectory
    abstract val out: DirectoryProperty

    @TaskAction fun copy() {
        val dir = out.get().dir("legal").asFile
        for (f in texts) f.copyTo(File(dir, "${f.name.removeSuffix(".txt")}.txt"), overwrite = true)
    }
}

val legalTexts = tasks.register<LegalTexts>("legalTexts") {
    texts.from(rootProject.files("NOTICE", "LICENSE", "LICENSES/Apache-2.0.txt", "LICENSES/OFL-1.1.txt",
        "LICENSES/CDLA-Permissive-2.0.txt"))
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(legalTexts, LegalTexts::out) }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.maplibre)
    implementation(libs.commons.compress)
    implementation(libs.play.services.location)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.security.crypto)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(project(":valhalla"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation("org.json:json:20240303") // real org.json in JVM tests (Android stubs it)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
