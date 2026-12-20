import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

group = "com.quire.pdf.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("quireAndroidApplication") {
            id = "quire.android.application"
            implementationClass = "QuireAndroidApplicationConventionPlugin"
        }
        register("quireAndroidLibrary") {
            id = "quire.android.library"
            implementationClass = "QuireAndroidLibraryConventionPlugin"
        }
        register("quireAndroidCompose") {
            id = "quire.android.compose"
            implementationClass = "QuireAndroidComposeConventionPlugin"
        }
        register("quireJvmLibrary") {
            id = "quire.jvm.library"
            implementationClass = "QuireJvmLibraryConventionPlugin"
        }
    }
}
