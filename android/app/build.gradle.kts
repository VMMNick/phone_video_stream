plugins {
    alias(libs.plugins.phonestream.android.application)
    alias(libs.plugins.phonestream.android.compose)
    alias(libs.plugins.phonestream.hilt)
}

android {
    namespace = "com.vmmnick.phonestream"

    defaultConfig {
        applicationId = "com.vmmnick.phonestream"
        versionCode = 3
        versionName = "0.3.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so CI can produce an installable release APK; use your own key to publish.
            signingConfig = signingConfigs.getByName("debug")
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
