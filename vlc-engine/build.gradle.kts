import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        load(localPropertiesFile.inputStream())
    }
}

fun env(name: String): String? = providers.environmentVariable(name).orNull

val isTestBuild = (findProperty("livetvTestBuild") as String?)?.toBoolean() == true

val releaseStoreFilePath = env("NUVIO_RELEASE_STORE_FILE")
    ?: localProperties.getProperty("NUVIO_RELEASE_STORE_FILE")
val releaseKeyAliasValue = env("NUVIO_RELEASE_KEY_ALIAS")
    ?: localProperties.getProperty("NUVIO_RELEASE_KEY_ALIAS", "livetv")
val releaseKeyPasswordValue = env("NUVIO_RELEASE_KEY_PASSWORD")
    ?: localProperties.getProperty("NUVIO_RELEASE_KEY_PASSWORD", "815787")
val releaseStorePasswordValue = env("NUVIO_RELEASE_STORE_PASSWORD")
    ?: localProperties.getProperty("NUVIO_RELEASE_STORE_PASSWORD", "815787")

val releaseStoreFile = releaseStoreFilePath
    ?.trim()
    ?.takeIf { it.isNotBlank() }
    ?.let { path -> File(path).let { if (it.isAbsolute) it else rootProject.file(path) } }
    ?: rootProject.file("keystore/livetv-fork.jks")

base {
    archivesName.set("vlc-engine")
}

android {
    namespace = "app.onetube.tv.vlc"
    compileSdk = 36

    defaultConfig {
        applicationId = if (isTestBuild) "app.onetube.tv.vlc.test" else "app.onetube.tv.vlc"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            keyAlias = releaseKeyAliasValue
            keyPassword = releaseKeyPasswordValue
            storeFile = releaseStoreFile
            storePassword = releaseStorePasswordValue
        }
    }

    buildTypes {
        debug {
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            val testAbiSplitsEnabled = (findProperty("livetvTestAbiSplits") as String?)?.toBoolean() == true
            val requestedTestAbi = (findProperty("livetvTestAbi") as String?)?.takeIf { it.isNotBlank() }
            if (isTestBuild && testAbiSplitsEnabled && requestedTestAbi != null) {
                require(requestedTestAbi in setOf("armeabi-v7a", "arm64-v8a", "x86_64")) {
                    "Unsupported test ABI: $requestedTestAbi"
                }
                include(requestedTestAbi)
            } else {
                include("armeabi-v7a", "arm64-v8a")
            }
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "lib/*/libc++_shared.so"
        }
    }
}

dependencies {
    implementation("org.videolan.android:libvlc-all:3.7.7")
}
