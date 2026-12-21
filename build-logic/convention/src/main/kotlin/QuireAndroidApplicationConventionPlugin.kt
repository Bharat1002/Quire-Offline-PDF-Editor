import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

class QuireAndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.application")
        pluginManager.apply("org.jetbrains.kotlin.android")

        extensions.configure<ApplicationExtension> {
            configureKotlinAndroid(this)
            defaultConfig.targetSdk = QuireSdkConfig.TARGET_SDK
            packaging {
                jniLibs {
                    useLegacyPackaging = false
                }
                resources {
                    excludes += setOf(
                        "/META-INF/{AL2.0,LGPL2.1}",
                        "/META-INF/DEPENDENCIES",
                        "/META-INF/INDEX.LIST",
                        "/DebugProbesKt.bin",
                        "/kotlin-tooling-metadata.json",
                        // BouncyCastle Post-Quantum & X509 CertPath tables unused by PDF AES-256 (~4 MB saved!)
                        "/org/bouncycastle/pqc/**",
                        "/org/bouncycastle/x509/CertPathReviewerMessages*.properties",
                    )
                }
            }
        }
    }
}
