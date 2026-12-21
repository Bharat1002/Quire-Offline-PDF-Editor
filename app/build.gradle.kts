import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.quire.android.application)
    alias(libs.plugins.quire.android.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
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

    val keystorePropsFile = rootProject.file("keystore.properties")
    val keystoreProps = Properties().apply {
        if (keystorePropsFile.exists()) {
            keystorePropsFile.inputStream().use { load(it) }
        }
    }
    val releaseStorePath = keystoreProps.getProperty("storeFile") ?: System.getenv("QUIRE_KEYSTORE_PATH")
    val releaseStorePassword = keystoreProps.getProperty("storePassword") ?: System.getenv("QUIRE_KEYSTORE_PASSWORD")
    val releaseKeyAlias = keystoreProps.getProperty("keyAlias") ?: System.getenv("QUIRE_KEY_ALIAS")
    val releaseKeyPassword = keystoreProps.getProperty("keyPassword") ?: System.getenv("QUIRE_KEY_PASSWORD")
    val hasReleaseSigning = !releaseStorePath.isNullOrBlank() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV3Signing = true
                enableV4Signing = true
            }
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
            // Uses production keystore when keystore.properties / QUIRE_KEYSTORE_* env vars are present;
            // safely falls back to debug signing for local & CI smoke verification.
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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

baselineProfile {
    dexLayoutOptimization = true
    automaticGenerationDuringBuild = false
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
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.serialization.json)

    baselineProfile(project(":baselineprofile"))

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
    description = "Inspects the release APK for native .so libraries, uncompressed ZIP storage, and ELF64 PT_LOAD 16 KB (2**14) alignment."
    dependsOn("assembleRelease")
    val releaseApkDir = layout.buildDirectory.dir("outputs/apk/release")
    doLast {
        val apk = releaseApkDir.get().asFile.listFiles()?.firstOrNull { it.extension == "apk" }
            ?: throw GradleException("Release APK not found in ${releaseApkDir.get().asFile.absolutePath}")
        ZipFile(apk).use { zip ->
            val soEntries = zip.entries().asSequence().filter { it.name.endsWith(".so") }.toList()
            if (soEntries.isEmpty()) {
                logger.lifecycle("PASS [verify16KbSupport] -> ${apk.name} bundles 0 native .so libraries (100% 16 KB compatible).")
                return@use
            }
            val violations = mutableListOf<String>()
            soEntries.forEach { entry ->
                val isStored = entry.method == ZipEntry.STORED
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val minLoadAlign = readMinElf64LoadAlignment(bytes)
                val alignLabel = if (minLoadAlign != null) "$minLoadAlign bytes" else "UNKNOWN"
                logger.lifecycle("  .so: ${entry.name} (method=${if (isStored) "STORED" else "DEFLATED"}, size=${entry.size} B, min PT_LOAD p_align=$alignLabel)")
                if (!isStored) {
                    violations += "${entry.name}: compressed (must be STORED)"
                }
                if (minLoadAlign == null || minLoadAlign < 16_384L) {
                    violations += "${entry.name}: ELF64 PT_LOAD p_align=$alignLabel (< 16384)"
                }
            }
            if (violations.isNotEmpty()) {
                throw GradleException("16 KB PAGE-SIZE VIOLATION:\n${violations.joinToString("\n")}")
            }
            logger.lifecycle("PASS [verify16KbSupport] -> ${soEntries.size} native .so entries verified STORED + ELF64 PT_LOAD p_align >= 16384 (2**14).")
        }
    }
}

fun readMinElf64LoadAlignment(elfBytes: ByteArray): Long? {
    if (elfBytes.size < 64) return null
    // Verify ELF magic 0x7F 'E' 'L' 'F' and ELFCLASS64 (2)
    if (elfBytes[0] != 0x7F.toByte() || elfBytes[1] != 'E'.code.toByte() ||
        elfBytes[2] != 'L'.code.toByte() || elfBytes[3] != 'F'.code.toByte() ||
        elfBytes[4] != 2.toByte()
    ) return null
    val order = if (elfBytes[5] == 1.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    val buf = ByteBuffer.wrap(elfBytes).order(order)
    val ePhoff = buf.getLong(32).toInt()
    val ePhentsize = buf.getShort(54).toInt() and 0xFFFF
    val ePhnum = buf.getShort(56).toInt() and 0xFFFF
    if (ePhoff <= 0 || ePhentsize < 56 || ePhnum <= 0) return null
    var minAlign: Long? = null
    for (i in 0 until ePhnum) {
        val off = ePhoff + i * ePhentsize
        if (off + 56 > elfBytes.size) break
        val pType = buf.getInt(off)
        if (pType == 1) { // PT_LOAD
            val pAlign = buf.getLong(off + 48)
            minAlign = if (minAlign == null) pAlign else minOf(minAlign, pAlign)
        }
    }
    return minAlign
}
