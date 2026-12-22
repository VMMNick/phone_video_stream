import java.util.Properties

plugins {
    alias(libs.plugins.phonestream.android.application)
    alias(libs.plugins.phonestream.android.compose)
    alias(libs.plugins.phonestream.hilt)
}

android {
    namespace = "com.vmmnick.phonestream"

    defaultConfig {
        applicationId = "com.vmmnick.phonestream"
        versionCode = 4
        versionName = "0.4.0"
    }

    // The release key lives outside the repository. keystore.properties (git-ignored) points to it:
    // storeFile=C:/path/phonestream-release.jks, storePassword=..., keyAlias=..., keyPassword=...
    val keystore = Properties().apply {
        rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
    }
    signingConfigs {
        if (keystore.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the release key (e.g. on CI) the APK is signed with the debug key so it still installs.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(projects.feature.stream)
    implementation(projects.core.data)
    implementation(projects.core.media)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
}
