import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Vivate for Windows 10/11 and Linux. A standalone Gradle build (run with ./gradlew -p desktop) so the Android
// build is untouched; it compiles the shared parsers from ../core directly.
plugins {
    kotlin("jvm") version "2.3.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
    id("org.jetbrains.compose") version "1.12.0"
    id("com.google.devtools.ksp") version "2.3.12"
}

repositories {
    mavenCentral()
    google()
}

kotlin {
    jvmToolchain(21)
    compilerOptions { optIn.add("androidx.compose.ui.ExperimentalComposeUiApi") }
}

sourceSets {
    main {
        kotlin.srcDir("../core/src/main/kotlin")
        // Code shared with the Android app (database, data, screens as they move over).
        kotlin.srcDir("../shared/src/main/kotlin")
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("com.squareup.okio:okio:3.16.4")
    implementation("com.squareup.moshi:moshi:1.15.2")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.2")
    implementation("org.tukaani:xz:1.10")
    implementation("com.google.zxing:core:3.5.3")
    implementation("xmlpull:xmlpull:1.1.3.1")
    implementation("net.sf.kxml:kxml2:2.3.0")
    implementation("uk.co.caprica:vlcj:4.8.3")
    // Game controllers on Windows (XInput); also what vlcj uses.
    implementation("net.java.dev.jna:jna:5.14.0")
    // P2P (torrent) sources from addons, as on Android; the natives for Windows and Linux.
    implementation("org.libtorrent4j:libtorrent4j:2.+")
    implementation("org.libtorrent4j:libtorrent4j-windows:2.+")
    implementation("org.libtorrent4j:libtorrent4j-linux:2.+")
    // The Android app's database (Room on the PC, with its own SQLite).
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-paging:2.8.5")
    implementation("androidx.sqlite:sqlite-bundled:2.6.2")
    implementation("androidx.paging:paging-common:3.3.6")
    implementation("org.json:json:20250517")
    implementation("androidx.datastore:datastore-preferences-core:1.3.0")
    ksp("androidx.room:room-compiler:2.8.5")
}

ksp {
    arg("room.generateKotlin", "true")
    arg("room.schemaLocation", layout.buildDirectory.dir("room-schemas").get().asFile.path)
}

val appVersion = (System.getenv("VIVATE_VERSION") ?: "1.0.0")

compose.desktop {
    application {
        mainClass = "app.vivate.desktop.MainKt"
        jvmArgs += listOf("-Xmx768m")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "Vivate"
            packageVersion = appVersion
            description = "Vivate IPTV player"
            vendor = "Dex1337x"
            copyright = "Vivate by Dex1337x, based on Tiviate by Amit Kumar. GNU GPL v3.0"
            licenseFile.set(project.file("../LICENSE"))
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            modules("java.naming", "java.net.http", "jdk.unsupported")
            windows {
                iconFile.set(project.file("icons/vivate.ico"))
                menuGroup = "Vivate"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "7d3f2a3e-5b1c-4c58-9d8e-2a6b0f6e9c11"
            }
            linux {
                iconFile.set(project.file("icons/vivate.png"))
                packageName = "vivate"
                debMaintainer = "dex1337x@users.noreply.github.com"
                menuGroup = "AudioVideo"
                appCategory = "AudioVideo"
            }
        }
    }
}
