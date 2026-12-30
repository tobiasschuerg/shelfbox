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
    namespace = "com.tobiasschuerg.shelfbox.tv"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // The same app as on the phone for the Play Store, the TV gets its own bundle
        applicationId = "com.tobiasschuerg.shelfbox"
        minSdk = 26
        targetSdk = 37
        versionCode = 6 // 0 modulo 3, see :app
        versionName = "1.1.0"
        versionNameSuffix = "-tv"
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
    implementation(libs.androidx.core)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.tv.material)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.zxing.core)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
}
