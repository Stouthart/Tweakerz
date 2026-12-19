import java.util.Properties

plugins {
    id("com.android.application")
}

layout.buildDirectory = layout.projectDirectory.dir("build.nosync") // iCloud Drive skips .nosync names.

android {
    namespace = "nl.stouthart.tweakerz"
    compileSdk = 37

    defaultConfig {
        applicationId = "nl.stouthart.tweakerz"
        minSdk = 36 // Android 16, as the Astra; the Galaxy and the Legion run 17.
        targetSdk = 37
        versionCode = 2
        versionName = "1.1"
    }

    buildFeatures {
        buildConfig = true // BuildConfig.VERSION_NAME, for Settings' last line
    }

    // The release key: its keystore and passwords in keystore.properties beside the project, kept out of git. Without
    // that file, as on another machine, the debug key signs.
    val keystore = rootProject.file("keystore.properties")
    signingConfigs {
        if (keystore.exists()) {
            val k = Properties().apply { keystore.inputStream().use { load(it) } }
            create("release") {
                storeFile = file(k.getProperty("storeFile"))
                storePassword = k.getProperty("storePassword")
                keyAlias = k.getProperty("keyAlias")
                keyPassword = k.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (keystore.exists()) "release" else "debug")
        }
    }

    // Kotlin's metadata for reflection, which the app doesn't use: about 11 KB of the APK.
    packaging {
        resources {
            excludes += "**/*.kotlin_builtins"
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2") // Tests only: nothing of it reaches the APK.
}

// The tests read the built-in fragments in res/raw: a change to one has them run again.
tasks.withType<Test>().configureEach { inputs.dir("src/main/res/raw") }
