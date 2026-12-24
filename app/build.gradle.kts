import java.util.Properties

plugins {
    id("com.android.application")
}

layout.buildDirectory = layout.projectDirectory.dir("build.nosync") // iCloud Drive skips .nosync names.

// The release key: its keystore and passwords in this file beside the project, kept out of git.
val keystore: File = rootProject.file("keystore.properties")

android {
    namespace = "nl.stouthart.tweakerz"
    compileSdk = 37

    defaultConfig {
        applicationId = "nl.stouthart.tweakerz"
        minSdk = 36 // Android 16, as the Astra; the Galaxy and the Legion run 17.
        targetSdk = 37
        versionCode = 4
        versionName = "1.3"
    }

    buildFeatures {
        buildConfig = true // BuildConfig.VERSION_NAME, for Settings' last line
    }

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
            signingConfig = if (keystore.exists()) signingConfigs.getByName("release") else null // See the foot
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

// No release without the release key, as on another machine: one signed with the debug key would pass for one.
tasks.matching { it.name == "packageRelease" || it.name == "packageReleaseBundle" }.configureEach {
    val key = keystore
    doFirst { if (!key.exists()) throw GradleException("No ${key.name}: a release needs the release key") }
}
