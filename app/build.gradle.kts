import java.util.zip.ZipEntry
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.quire.android.application)
    alias(libs.plugins.quire.android.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.quire.pdf"

    defaultConfig {
        applicationId = "com.quire.pdf"
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Use debug signing only for local smoke verification until release keystore is configured
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:pdf-engine"))
    implementation(project(":core:ui"))
    implementation(project(":feature:home"))
    implementation(project(":feature:viewer"))
    implementation(project(":feature:tools"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
}

// ============================================================================
// Quire Zero-Network & Android 15+ 16 KB Guardrail Tasks
// ============================================================================

val forbiddenManifestPermissions = listOf(
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "com.google.android.gms.permission.AD_ID",
    "android.permission.ACCESS_ADSERVICES_AD_ID",
    "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
)

val forbiddenDependencyFragments = listOf(
    "com.squareup.okhttp3",
    "com.squareup.retrofit2",
    "io.ktor",
    "com.google.firebase",
    "com.google.android.gms",
    "coil-network",
    "pdf-ocr-play-services",
    "com.android.billingclient",
    "io.sentry",
)

tasks.register("verifyNoInternetPermission") {
    group = "verification"
    description = "Fails if any forbidden network, ad, or broad-storage permission appears in merged manifests."
    dependsOn("processDebugManifest", "processReleaseManifest")
    val debugManifest = layout.buildDirectory.file("intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml")
    val releaseManifest = layout.buildDirectory.file("intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml")
    doLast {
        listOf("debug" to debugManifest.get().asFile, "release" to releaseManifest.get().asFile).forEach { (variant, file) ->
            if (!file.exists()) {
                throw GradleException("Merged $variant manifest not found at ${file.absolutePath}")
            }
            val xml = file.readText()
            val violations = forbiddenManifestPermissions.filter { xml.contains(it) }
            if (violations.isNotEmpty()) {
                throw GradleException("ZERO-NETWORK VIOLATION in $variant merged manifest: $violations")
            }
            logger.lifecycle("PASS [verifyNoInternetPermission:$variant] -> 0 forbidden permissions.")
        }
    }
}

tasks.register("verifyForbiddenSdkDependencies") {
    group = "verification"
    description = "Fails if any network, analytics, ad, billing, or Play-Services SDK is resolved in runtime classpaths."
    val debugCoords = configurations.named("debugRuntimeClasspath").map { cfg ->
        cfg.incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion?.toString() }
    }
    val releaseCoords = configurations.named("releaseRuntimeClasspath").map { cfg ->
        cfg.incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion?.toString() }
    }
    val banned = forbiddenDependencyFragments
    doLast {
        listOf("debugRuntimeClasspath" to debugCoords.get(), "releaseRuntimeClasspath" to releaseCoords.get()).forEach { (name, coords) ->
            val violations = coords.filter { coord ->
                banned.any { fragment -> coord.contains(fragment, ignoreCase = true) }
            }
            if (violations.isNotEmpty()) {
                throw GradleException("FORBIDDEN SDK VIOLATION in $name:\n${violations.joinToString("\n")}")
            }
            logger.lifecycle("PASS [verifyForbiddenSdkDependencies:$name] -> checked ${coords.size} components, 0 violations.")
        }
    }
}

tasks.register("verifyNoRemoteLoadingCode") {
    group = "verification"
    description = "Scans production Kotlin/Java sources across all modules for app-initiated HTTP/socket/remote URL loaders."
    val rootDirSnapshot = rootProject.projectDir
    val sourceDirs = rootProject.subprojects.map { it.file("src/main") }
    val forbiddenPatterns = listOf(
        Regex("""\bHttpURLConnection\b"""),
        Regex("""\bHttpsURLConnection\b"""),
        Regex("""\bjava\.net\.Socket\b"""),
        Regex("""\bOkHttpClient\b"""),
        Regex("""\.loadUrl\(\s*"https?://"""),
    )
    doLast {
        val findings = mutableListOf<String>()
        sourceDirs.forEach { mainSrc ->
            if (mainSrc.exists()) {
                mainSrc.walkTopDown()
                    .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                    .forEach { srcFile ->
                        val text = srcFile.readText()
                        forbiddenPatterns.forEach { pattern ->
                            if (pattern.containsMatchIn(text)) {
                                findings += "${srcFile.relativeTo(rootDirSnapshot)} matched ${pattern.pattern}"
                            }
                        }
                    }
            }
        }
        if (findings.isNotEmpty()) {
            throw GradleException("REMOTE LOADING CODE VIOLATION:\n${findings.joinToString("\n")}")
        }
        logger.lifecycle("PASS [verifyNoRemoteLoadingCode] -> 0 remote loading patterns in production sources.")
    }
}

tasks.register("verify16KbSupport") {
    group = "verification"
    description = "Inspects the release APK for native .so libraries and reports ABI + uncompressed ZIP storage status."
    dependsOn("assembleRelease")
    val releaseApkDir = layout.buildDirectory.dir("outputs/apk/release")
    doLast {
        val apk = releaseApkDir.get().asFile.listFiles()?.firstOrNull { it.extension == "apk" }
            ?: throw GradleException("Release APK not found in ${releaseApkDir.get().asFile.absolutePath}")
        ZipFile(apk).use { zip ->
            val soEntries = zip.entries().asSequence().filter { it.name.endsWith(".so") }.toList()
            if (soEntries.isEmpty()) {
                logger.lifecycle("PASS [verify16KbSupport] -> ${apk.name} bundles 0 native .so libraries (100% 16 KB compatible).")
            } else {
                val compressed = soEntries.filter { it.method != ZipEntry.STORED }
                soEntries.forEach { entry ->
                    logger.lifecycle("  .so: ${entry.name} (method=${if (entry.method == 0) "STORED" else "DEFLATED"}, size=${entry.size} bytes)")
                }
                if (compressed.isNotEmpty()) {
                    throw GradleException("16 KB VIOLATION: compressed .so entries found: ${compressed.map { it.name }}")
                }
                logger.lifecycle("PASS [verify16KbSupport] -> ${soEntries.size} native .so entries are STORED uncompressed (verify ELF LOAD 2**14 via llvm-objdump in Wave 5).")
            }
        }
    }
}
