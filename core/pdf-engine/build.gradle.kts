plugins {
    alias(libs.plugins.quire.android.library)
}

android {
    namespace = "com.quire.pdf.core.pdfengine"
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // Isolated PDFBox-Android dependency (Apache 2.0, pure Java, zero .so)
    implementation(libs.pdfbox.android)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
