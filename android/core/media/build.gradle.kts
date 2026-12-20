plugins {
    alias(libs.plugins.phonestream.android.library)
    alias(libs.plugins.phonestream.hilt)
}

android {
    namespace = "com.vmmnick.phonestream.core.media"
}

dependencies {
    api(projects.core.domain)
    implementation(projects.core.streaming)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.kotlinx.coroutines.android)
}
