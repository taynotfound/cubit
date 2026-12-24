import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from keystore.properties (not in git). Without it, release builds come out unsigned, which
// is what F-Droid's build server expects before it checks the result against our signed APK.
val keystore = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "com.cubit.game"
    compileSdk = 36
    defaultConfig {
        applicationId = "de.taymaerz.cubit"
        minSdk = 24
        targetSdk = 36
        versionCode = 34
        versionName = "1.12.1"
        manifestPlaceholders["appLabel"] = "Cubit"
    }
    buildFeatures { buildConfig = true }
    // Three stores, one app. Each build asks its own store, and only that one, whether there's a newer version: its
    // copy of StoreUpdates.kt is in src/github, src/fdroid or src/play. Play also doesn't allow links to outside
    // payments, so its build has no Ko-fi or Sponsors buttons.
    // "clone" is the GitHub build under a second package name (Cubit-clone.apk on the releases page), for a second
    // Cubit next to the one from a store: its own icon label, its own progress, updates from GitHub.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"; buildConfigField("boolean", "DONATE", "true"); buildConfigField("boolean", "TESTER_ASK", "true")
            buildConfigField("String", "APK", "\"Cubit.apk\"")
        }
        create("clone") {
            dimension = "store"; buildConfigField("boolean", "DONATE", "true"); buildConfigField("boolean", "TESTER_ASK", "false")
            buildConfigField("String", "APK", "\"Cubit-clone.apk\"")
            applicationIdSuffix = ".clone"
            manifestPlaceholders["appLabel"] = "Cubit Clone"
        }
        create("fdroid") { dimension = "store"; buildConfigField("boolean", "DONATE", "true"); buildConfigField("boolean", "TESTER_ASK", "false") }
        create("play") { dimension = "store"; buildConfigField("boolean", "DONATE", "false"); buildConfigField("boolean", "TESTER_ASK", "false") }
    }
    signingConfigs {
        if (keystore.isNotEmpty()) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
            vcsInfo.include = false // the embedded git commit would make builds from a source tarball differ
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // Keep the APK reproducible: no build-time dependency metadata blob (F-Droid also can't read Google's encrypted one).
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies {
    // Google Play build only: Play's own in-app update check (src/play/.../StoreUpdates.kt). It is the one way to
    // know what Play offers an install. The GitHub and F-Droid builds get no Google code and no AndroidX.
    "playImplementation"("com.google.android.play:app-update:2.1.0")
    testImplementation("junit:junit:4.13.2")
}

// The in-app "What's new" reads CHANGELOG.md itself, copied in at build time, so there's only one copy to keep.
val changelogDir = layout.buildDirectory.dir("generated/changelog")
val copyChangelog = tasks.register<Copy>("copyChangelog") { from(rootProject.file("CHANGELOG.md")); into(changelogDir) }
android.sourceSets["main"].assets.srcDir(changelogDir)
// The clone is the GitHub build: same code, same place to ask for updates.
android.sourceSets["clone"].java.srcDir("src/github/java")
tasks.named("preBuild") { dependsOn(copyChangelog) }
