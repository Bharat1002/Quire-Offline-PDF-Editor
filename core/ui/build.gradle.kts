plugins {
    alias(libs.plugins.quire.android.library)
    alias(libs.plugins.quire.android.compose)
}

android {
    namespace = "com.quire.pdf.core.ui"
}

dependencies {
    api(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.material.icons.extended)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
}
