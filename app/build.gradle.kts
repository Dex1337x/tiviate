import java.util.Properties
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")
    // Vivate: code shared with the Windows / Linux app (desktop/), compiled into both.
    sourceSets["main"].java.srcDir("$rootDir/shared/src/main/kotlin")
    namespace = "app.tiviate"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.tiviate"
        minSdk = 24
        targetSdk = 35
        versionCode = 39
        versionName = "0.8.0"
        testInstrumentationRunner = "app.tiviate.TiviateTestRunner"
        // Each instrumented test runs in a fresh process with cleared app data.
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
        // F-Droid builds (-Pfdroid) leave updates to F-Droid: no GitHub check and no install permission.
        buildConfigField("boolean", "SELF_UPDATE", (!project.hasProperty("fdroid")).toString())
        // Tiviate Mod: builds from your fork (-PmodBuild=<run number> -PupdateRepo=<owner/repo>) get a rising version,
        // 0.7.7.<run>, and look for updates on that fork's GitHub Releases.
        val modBuild = (project.findProperty("modBuild") as String?)?.toIntOrNull()
        if (modBuild != null) {
            versionCode = (versionCode ?: 1) * 1000 + modBuild
            versionName = "$versionName.$modBuild"
        }
        val updateRepo = (project.findProperty("updateRepo") as String?) ?: "Amitk2108/tiviate"
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        // Tiviate Mod: ARM only (every Android TV box and phone); keeps VLC's and FFmpeg's native code to two copies.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }
    if (project.hasProperty("fdroid")) sourceSets["release"].manifest.srcFile("src/fdroid/AndroidManifest.xml")

    // No Google-encrypted dependency list in the APK: F-Droid and IzzyOnDroid reject it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    val keystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Modified build ("Tiviate Mod"): its own app, installed next to the official Tiviate with its own
            // settings and data; the name and icon colour come from src/debug/res.
            applicationIdSuffix = ".mod"
            versionNameSuffix = "-mod"
        }
        release {
            // Tiviate Mod: the optimised (R8) build is the one to install: its own app next to the official one,
            // signed with your key from keystore.properties, or the debug key when there is none.
            applicationIdSuffix = ".mod"
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
        animationsDisabled = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        // Tiviate Mod: VLC and FFmpeg may both bring the C++ runtime.
        jniLibs.pickFirsts += setOf("**/libc++_shared.so")
    }
}

tasks.withType<Test>().configureEach {
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(21)
    }
    testLogging {
        events("started", "passed", "skipped", "failed")
        showStandardStreams = true
    }
}

kotlin { jvmToolchain(17) }

ksp {
    arg("room.generateKotlin", "true")
    // Exported schemas let migrations be checked, so an update never wipes the viewer's data.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    // Saving downloads into a folder the viewer picks, so other apps can open them.
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    // Menu and option icons (Apache-2.0); R8 keeps only the ones used.
    implementation(libs.compose.icons)
    // Android TV home screen rows (Favorites, Recent).
    implementation(libs.tvprovider)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.tv.material)
    implementation(libs.coroutines.android)
    implementation(libs.profileinstaller)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.room.paging)
    // AC3/E-AC3/DTS/MP2 audio the TV chip cannot decode (GPL-3.0; see NOTICE).
    implementation(libs.media3.ffmpeg.decoder)
    ksp(libs.room.compiler)
    androidTestImplementation(libs.room.testing)
    // room-testing reads schemas with kotlinx-serialization-json 1.8.1; tests resolve against the app's
    // classpath, so the app carries the matching core (Room pulls in 1.7.3 otherwise).
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.paging.runtime)
    implementation(libs.paging.compose)
    implementation(libs.okhttp)
    // Tiviate Mod: the official WireGuard library for the PIA VPN.
    implementation("com.wireguard.android:tunnel:1.0.20230706")
    // Tiviate Mod: VLC as a second player (LGPL 2.1).
    implementation("org.videolan.android:libvlc-all:3.6.0")
    // Vivate: P2P (torrent) sources from addons, off unless turned on in Settings → Addons.
    implementation("org.libtorrent4j:libtorrent4j:2.+")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.+")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.+")
    implementation(libs.work.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    // DASH (.mpd): most DRM-protected channels (Widevine, ClearKey, PlayReady) come this way.
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.svg)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.work.testing)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.uiautomator)
    // Compose's test library brings Espresso 3.5, which fails on Android 16 phones; 3.7 works on both.
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.coroutines.test)
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)
}
