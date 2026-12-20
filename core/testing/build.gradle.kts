plugins {
    alias(libs.plugins.quire.android.library)
}

android {
    namespace = "com.quire.pdf.core.testing"
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    api(project(":core:database"))
    api(project(":core:pdf-engine"))
    implementation(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.coroutines.test)
    api(libs.junit)
}
