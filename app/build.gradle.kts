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
        versionCode = 28
        versionName = "1.10.3"
    }
    buildFeatures { buildConfig = true }
    // Three stores, one app: the GitHub build checks GitHub for new releases; the F-Droid and Play builds leave updates
    // to their store. Play also doesn't allow links to outside payments, so its build has no Ko-fi or Sponsors buttons.
    flavorDimensions += "store"
    productFlavors {
        create("github") { dimension = "store"; buildConfigField("boolean", "UPDATE_CHECK", "true"); buildConfigField("boolean", "DONATE", "true"); buildConfigField("boolean", "TESTER_ASK", "true") }
        create("fdroid") { dimension = "store"; buildConfigField("boolean", "UPDATE_CHECK", "false"); buildConfigField("boolean", "DONATE", "true"); buildConfigField("boolean", "TESTER_ASK", "false") }
        create("play") { dimension = "store"; buildConfigField("boolean", "UPDATE_CHECK", "false"); buildConfigField("boolean", "DONATE", "false"); buildConfigField("boolean", "TESTER_ASK", "false") }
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
    testImplementation("junit:junit:4.13.2")
}

// The in-app "What's new" reads CHANGELOG.md itself, copied in at build time, so there's only one copy to keep.
val changelogDir = layout.buildDirectory.dir("generated/changelog")
val copyChangelog = tasks.register<Copy>("copyChangelog") { from(rootProject.file("CHANGELOG.md")); into(changelogDir) }
android.sourceSets["main"].assets.srcDir(changelogDir)
tasks.named("preBuild") { dependsOn(copyChangelog) }
