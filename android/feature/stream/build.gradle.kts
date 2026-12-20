plugins {
    alias(libs.plugins.phonestream.android.library)
    alias(libs.plugins.phonestream.android.compose)
    alias(libs.plugins.phonestream.hilt)
}

android {
    namespace = "com.vmmnick.phonestream.feature.stream"
}

dependencies {
    implementation(projects.core.domain)
    implementation(projects.core.media)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
}
