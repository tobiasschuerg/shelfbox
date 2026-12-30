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
    namespace = "com.tobiasschuerg.shelfbox.wear"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // The same app as on the phone, which the login from there needs too. The watch gets its own bundle
        applicationId = "com.tobiasschuerg.shelfbox"
        minSdk = 30 // Wear OS 3
        targetSdk = 37
        versionCode = 4 // 1 modulo 3, see :app
        versionName = "1.0.0"
        versionNameSuffix = "-wear"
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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without the upload key the build still works, but Play rejects it
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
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
    implementation(libs.androidx.core)
    implementation(libs.play.services.wearable)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.material3) // only for the type of the shared colors
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
}
