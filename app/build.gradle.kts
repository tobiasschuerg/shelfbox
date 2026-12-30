import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The upload key and its password are kept outside the repository, see docs/play-store.md
val keystoreDir = File(System.getProperty("user.home"), ".shelfbox")
val keystoreProperties = providers.fileContents(layout.projectDirectory.file(File(keystoreDir, "keystore.properties").path))
    .asText.orNull?.let { text -> Properties().apply { load(text.reader()) } }

android {
    namespace = "com.tobiasschuerg.shelfbox"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.tobiasschuerg.shelfbox"
        minSdk = 26
        targetSdk = 37
        versionCode = 5 // 2 modulo 3, TV: 0, watch: 1. Each app adds 3 per release
        versionName = "1.1.0"
        versionNameSuffix = "-phone"
    }

    signingConfigs {
        keystoreProperties?.let { properties ->
            create("upload") {
                storeFile = keystoreDir.resolve(properties.getProperty("storeFile"))
                storePassword = properties.getProperty("storePassword")
                keyAlias = properties.getProperty("keyAlias")
                keyPassword = properties.getProperty("storePassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the upload key the build still works, but Play rejects it
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":common"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.core)
    implementation(libs.androidx.browser)
    implementation(libs.play.services.wearable)
    implementation(libs.zxing.core)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
}
