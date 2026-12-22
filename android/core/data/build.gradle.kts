plugins {
    alias(libs.plugins.phonestream.android.library)
    alias(libs.plugins.phonestream.hilt)
}

android {
    namespace = "com.vmmnick.phonestream.core.data"
}

dependencies {
    implementation(projects.core.domain)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
