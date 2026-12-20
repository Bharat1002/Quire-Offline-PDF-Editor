# Quire: Offline PDF Editor — Architecture, Contracts & Engineering Rules

> **MANDATORY SOURCE OF TRUTH FOR ALL AGENTS & SUBAGENTS (v3.1):**  
> Read this entire file, `DECISION_LOG.md`, and your assigned brief in `docs/subagents/` before creating or editing any code. Violating Section 1 or Section 2 is a blocking defect. If a shared contract needs a change, file `[CONTRACT_CHANGE_REQUEST]` to the Coordinator—never alter frozen contracts in parallel.

---

## 1. Non-Negotiable Engineering Invariants

### 1.1 Offline & Privacy Guarantee
1. **Zero Network Permissions:** Neither Debug nor Release merged `AndroidManifest.xml` may contain `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `AD_ID`, `ACCESS_ADSERVICES_*`, or `MANAGE_EXTERNAL_STORAGE`.
2. **Zero Network / Telemetry SDKs:** Never add HTTP clients (`okhttp`, `retrofit`, `ktor`), analytics/crash SDKs (`firebase`, `sentry`, `crashlytics`), ads, Play Billing, `coil-network-*`, `androidx.pdf:pdf-ocr-play-services`, or remote font/asset loaders.
3. **Zero Remote Code Paths:** No `HttpURLConnection`, `Socket`, remote `WebView.loadUrl`, or network-required TTS voices (`Voice.isNetworkConnectionRequired == true`).
4. **Honest SAF Disclosure:** Android's system SAF picker may surface external cloud providers installed by the user. Never claim third-party providers are offline; guarantee that **Quire itself** initiates zero network traffic and transmits files only via explicit user Android Sharesheet actions.
5. **Zero Sensitive Logging & Zero Cloud Backup:** Never log PDF contents, passwords, signature pixels, or full SAF content URIs. Set `android:allowBackup="false"` and exclude private pending/signature files from device backup/transfer rules.

### 1.2 Android 15+ Platform & Lightweight Build Baseline
* `minSdk = 35`, `compileSdk = 36`, `targetSdk = 36`.
* **AGP Floor:** `8.9.0+` (verified in Wave 0 and documented in `docs/BUILD_ENVIRONMENT.md`).
* **Annotation Processing:** KSP only (Room, Kotlinx Serialization). **Never KAPT.**
* **No Legacy SDK Branches:** Do NOT write `Build.VERSION.SDK_INT < 35` compatibility branches. **DO** check runtime SDK extensions (`SdkExtensions.getExtensionVersion(...)`) before invoking `@RequiresExtension`-annotated Jetpack APIs (such as `EditablePdfViewerFragment`, which requires extension `S` version `18`).
* **Native `.so` Audit Discipline:** Every direct or transitive `.so` file (including `androidx.ink` native loader if adopted) must be recorded with ABI, license, size delta, ZIP alignment, and `2**14` (16 KB) ELF `LOAD` alignment.
* **Lightweight Runtime Defaults (ADR-009, ADR-010):**
  * Use **manual constructor injection** (`QuireAppContainer` in `:app`) — do NOT add Hilt/Koin unless justified via ADR.
  * Do NOT add **WorkManager** solely for cache cleanup — use startup/post-op cleanup + `onTrimMemory`.
  * Do NOT add **Coil** or animation frameworks (e.g., Lottie) by default — use platform `BitmapFactory` (`inSampleSize`) + byte-capped `LruCache` + vector drawables.

### 1.3 Concurrency, Memory & File Safety Rules
1. **Zero Main-Thread I/O:** All SAF I/O, Room/DataStore access, `PdfRenderer` calls, and mutation calls execute off-main via injected `QuireDispatchers` (`io` for blocking I/O/PDFBox, `default` for CPU pixel/text transforms).
2. **Never Buffer Full PDFs in RAM:** Never call `inputStream.readBytes()` on a PDF. Always stream with fixed-size buffers (`64 KB`).
3. **Seekable Descriptor + Pipe Spooling (`PdfSourceResolver`):** `PdfRenderer` requires a seekable `ParcelFileDescriptor`. Probe provider descriptors; if pipe-backed/non-seekable, stream-copy to `cacheDir/import-spool/` with free-space preflight, progress, and cancellation.
4. **Accurate `PdfRenderer` Page-Lifetime Serialization:** Android 15 `PdfRenderer` is internally synchronized (thread-safe), **but only ONE `PdfRenderer.Page` may be open at any instant**. Enforce a per-session `Mutex` / page gate in `reader/**`, open → render/search → close promptly in `finally`, and never expose live `PdfRenderer` or `Page` handles outside `:core:pdf-engine`.
5. **Disk-Backed PDFBox Scratch:** Every PDFBox load MUST use disk-backed temp storage pointed at Quire's managed `cacheDir/scratch/` directory (verify the exact `MemoryUsageSetting` overload in Wave 0). Initialize `PDFBoxResourceLoader` lazily and thread-safely on `io` only on first mutation call—never in `Application.onCreate()`.
6. **Never Swallow `CancellationException`:** Check `currentCoroutineContext().ensureActive()` between pages/images, clean up `.part` files in `finally`, and **always rethrow `CancellationException`**. Map cancellation to `PdfError.Cancelled` only at the UI boundary.
7. **Ownership-Safe Bitmap Caches:** Use byte-capped `LruCache` (separate thumbnail & rendered-page budgets, responsive to `onTrimMemory`). Never call `Bitmap.recycle()` while a Compose `ImageBitmap` may still hold a reference to it.

### 1.4 Three-Class Storage & Non-Destructive Export Transaction (ADR-004, ADR-005)

| Storage Class | Location | Evictable by OS? | Purpose |
| :--- | :--- | :--- | :--- |
| **In-Memory Cache** | Byte-capped `LruCache` | Yes (RAM pressure / `onTrimMemory`) | Active page bitmaps & visible thumbnails |
| **Disposable Scratch** | `cacheDir/scratch/`, `cacheDir/import-spool/`, `cacheDir/thumbnails/` | **Yes** | PDFBox scratch, non-seekable URI spools, cover previews |
| **Durable Pending & User Assets** | `noBackupFilesDir/pending/` & `filesDir/signatures/` | **No** (survives cache eviction & process death; never cloud-backed) | Validated pending outputs awaiting user export/retry; saved transparent signature PNGs |

**Mandatory Export Transaction (Save a Copy — Original Source NEVER Overwritten in MVP):**
1. Allocate a unique `.part` file in `noBackupFilesDir/pending/`.
2. Execute mutation/write and close all streams/documents.
3. **Validate** the `.part` file (non-zero size, `%PDF-` header, reopen & verify expected page count/encryption state without reading the entire file into RAM).
4. Atomically rename `.part` → `<pendingId>.pdf` on the same local filesystem and register an opaque `PendingPdfOutput` record (never leaking raw absolute file paths to UI!).
5. User picks destination via SAF `CreateDocument("application/pdf")` or `OpenDocumentTree`.
6. Stream pending file to destination URI with fixed buffers, flush, and close.
7. **Honest SAF Failure Handling:** Generic SAF providers do **not** guarantee atomic writes. If destination streaming fails mid-write, best-effort delete the partial destination document if supported, **retain the local pending output**, and surface a clear **Retry Save / Discard** UI.
8. Only after confirmed export completion delete the pending file. On next app startup, delete orphan `.part` files automatically and offer recovery for any valid unexpired pending outputs.

---

## 2. Module Graph & Shared-Module Boundary Rules

```text
:app                 MainActivity, QuireAppContainer, QuireNavHost, Intent routing, Manifest
  ├── :feature:home     (Agent 07)
  ├── :feature:viewer   reader/** (Agent 08) + annotation/** (Agent 09) + Coordinator shell
  ├── :feature:tools    creation/** (Agent 10) + pages/** (Agent 11) + utilities/** (Agent 12)
  └── :core:ui          (Agent 06)

:core:model          Pure Kotlin/JVM (0 android.* imports) — Frozen contracts (Agent 01)
:core:common         SAF UriAccess, PdfSourceResolver, 3-class StagingStore, Dispatchers (Agent 02)
:core:database       Room DB, DataStore Prefs, repositories, KSP schema exports (Agent 03)
:core:pdf-engine     reader/** (Agent 04) + mutation/** (Agent 05) — ONLY module importing PDFBox
:core:testing        Fakes, synthetic PDF fixture generator, coroutine rules (Agent 01 / 13)
:baselineprofile     Macrobenchmarks & AOT Baseline Profiles (Agent 13)
```

### Zero-Collision Rules for Shared Modules
* **Strict Dependency Direction:** `:feature:*` → `:core:*` only. Zero feature-to-feature dependencies. Zero `pdfbox-android` outside `:core:pdf-engine/mutation`.
* **Shared-Module Package Ownership:**
  * `:core:pdf-engine`: Agent 04 writes ONLY `reader/**` (exporting `PdfReadEngineFactory`); Agent 05 writes ONLY `mutation/**` (exporting `PdfMutationEngineFactory`).
  * `:feature:viewer`: Agent 08 writes ONLY `reader/**` (exporting `ViewerReaderPane` + `ViewerCoordinateBridge`); Agent 09 writes ONLY `annotation/**` (exporting `AnnotationOverlayHost` + `SignaturePadSheet`). Coordinator wires the thin top-level `ViewerScreen.kt` shell in Wave 5 (or Wave 2 integration).
  * `:feature:tools`: Agent 10 owns `creation/**`, Agent 11 owns `pages/**`, Agent 12 owns `utilities/**` — each exporting standalone screen entry points wired in `:app`'s `QuireNavHost`.
* **Centralized Build Ownership:** Only Agent 01 (Wave 0) and the Coordinator (post-Wave 0) modify `gradle/libs.versions.toml`, module `build.gradle.kts`, `AndroidManifest.xml`, `QuireAppContainer`, and `QuireNavHost`.

---

## 3. Frozen Shared Kotlin Contracts

> Wave 0 (Agent 01) creates these types in `:core:model` and `:core:common` after `docs/spikes/FEASIBILITY_DECISIONS.md` sign-off.

### 3.1 `:core:model` — Pure Kotlin Types (Zero `android.*` Imports)

```kotlin
package com.quire.pdf.core.model

import kotlinx.serialization.Serializable

/** Typed, privacy-safe error taxonomy (never embed full URIs or raw stack traces). */
sealed interface PdfError {
    data class FileNotFound(val safeDisplayName: String? = null) : PdfError
    data object PermissionRevoked : PdfError
    data object ReadOnlySource : PdfError
    data object DestinationUnavailable : PdfError
    data object DestinationWriteFailed : PdfError
    data class PasswordRequired(val safeDisplayName: String? = null) : PdfError
    data object InvalidPassword : PdfError
    data object UnsupportedEncryption : PdfError
    data class CorruptedDocument(val safeMessage: String) : PdfError
    data class UnsupportedFeature(val feature: String, val detail: String? = null) : PdfError
    data class InvalidPageRange(val expression: String, val pageCount: Int) : PdfError
    data class InsufficientStorage(val requiredBytes: Long?, val availableBytes: Long?) : PdfError
    data class OutputValidationFailed(val reason: String) : PdfError
    data object Cancelled : PdfError // UI state only; suspend code MUST rethrow CancellationException
    data class Unknown(val safeMessage: String, val causeType: String? = null) : PdfError
}

sealed interface QuireResult<out T> {
    data class Success<T>(val data: T, val warnings: List<String> = emptyList()) : QuireResult<T>
    data class Failure(val error: PdfError) : QuireResult<Nothing>
}

enum class PdfOperationStage {
    PREPARING, SPOOLING_INPUT, PARSING, PROCESSING_PAGES, WRITING_OUTPUT, VALIDATING, EXPORTING,
}

/** Honest progress model: completed/total are null when indeterminate. */
data class PdfOperationProgress(
    val stage: PdfOperationStage,
    val completed: Long? = null,
    val total: Long? = null,
    val itemLabel: String? = null,
) {
    val fraction: Float?
        get() = if (completed == null || total == null || total <= 0L) null
        else (completed.toFloat() / total).coerceIn(0f, 1f)
}

/** Short-lived password wrapper avoiding accidental toString() logging. */
class PdfPassword(chars: CharArray) {
    private val value: CharArray = chars.copyOf()
    fun asCharArrayCopy(): CharArray = value.copyOf()
    fun asStringUnsafe(): String = String(value)
    fun clear() { value.fill('\u0000') }
    override fun toString(): String = "PdfPassword(***)"
}

/** Opaque handle to a validated output waiting in durable pending storage (no raw paths!). */
data class PendingPdfOutput(
    val id: String,
    val suggestedFileName: String,
    val byteSize: Long,
    val pageCount: Int,
    val createdEpochMs: Long,
    val operationLabel: String,
    val warnings: List<String> = emptyList(),
)

enum class DocumentAccessState { PERSISTENT_READ_WRITE, PERSISTENT_READ_ONLY, TEMPORARY, UNAVAILABLE, UNKNOWN }

data class RecentDocument(
    val uriString: String,
    val displayName: String,
    val mimeType: String = "application/pdf",
    val fileSizeBytes: Long?,
    val pageCount: Int?,
    val lastReadPageIndex: Int, // 0-based internally; UI displays +1
    val lastOpenedEpochMs: Long,
    val isFavorite: Boolean,
    val accessState: DocumentAccessState,
    val thumbnailKey: String? = null,
    val sourceVersionHint: String? = null,
)

data class PdfBookmark(
    val id: Long = 0,
    val documentUri: String,
    val pageIndex: Int, // 0-based
    val label: String,
    val createdEpochMs: Long,
)

data class SavedSignature(
    val id: Long = 0,
    val label: String,
    val assetKey: String, // relative key inside filesDir/signatures/, never raw path
    val aspectRatio: Float,
    val createdEpochMs: Long,
)

data class PdfDocumentInfo(
    val pageCount: Int,
    val isPasswordProtected: Boolean,
    val supportsTextSearch: Boolean,
    val supportsTextSelection: Boolean,
    val formSupport: PdfFormSupport,
    val title: String? = null,
    val author: String? = null,
    val creator: String? = null,
    val producer: String? = null,
)

enum class PdfFormSupport { NONE, ACROFORM_SUPPORTED, XFA_READ_ONLY, UNSUPPORTED }

data class PdfPageInfo(
    val pageIndex: Int,
    val widthPt: Float,
    val heightPt: Float,
    val rotationDegrees: Int,
)

data class PdfOutlineItem(
    val title: String,
    val pageIndex: Int,
    val children: List<PdfOutlineItem> = emptyList(),
)

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun clamped(): NormalizedRect = NormalizedRect(
        left.coerceIn(0f, 1f), top.coerceIn(0f, 1f),
        right.coerceIn(0f, 1f), bottom.coerceIn(0f, 1f),
    )
}

data class PdfSearchMatch(
    val pageIndex: Int,
    val matchIndexOnPage: Int,
    val boundsNormalized: List<NormalizedRect>,
)

enum class ReadingMode { STANDARD, DARK_SMART_INVERT, SEPIA }
enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val useDynamicColor: Boolean = true,
    val defaultReadingMode: ReadingMode = ReadingMode.STANDARD,
    val keepScreenOnWhileReading: Boolean = false,
    val hideFromRecentsScreenshot: Boolean = false,
    val appLockEnabled: Boolean = false,
)

enum class PdfPageSize(val widthPt: Float, val heightPt: Float) {
    A4(595f, 842f), LETTER(612f, 792f), FIT_TO_IMAGE(0f, 0f),
}

enum class PageMargin(val marginPt: Float) { NONE(0f), SMALL(18f), NORMAL(36f) }

enum class RotationDegrees(val degrees: Int) {
    DEG_0(0), DEG_90(90), DEG_180(180), DEG_270(270);
    fun rotatedCw(): RotationDegrees = entries[(ordinal + 1) % 4]
}

data class ImageToPdfItem(
    val uriString: String,
    val rotation: RotationDegrees = RotationDegrees.DEG_0,
    val cropNormalized: NormalizedRect? = null,
)

data class ImagesToPdfRequest(
    val items: List<ImageToPdfItem>,
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val margin: PageMargin = PageMargin.SMALL,
    val jpegQuality: Int = 82,
    val suggestedFileName: String = "Quire_Images.pdf",
)

data class TextToPdfRequest(
    val title: String,
    val bodyText: String,
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val margin: PageMargin = PageMargin.NORMAL,
    val suggestedFileName: String = "Quire_Note.pdf",
)

data class PageTransformSpec(
    val sourcePageIndex: Int,
    val additionalRotation: RotationDegrees = RotationDegrees.DEG_0,
)

data class SignatureStampSpec(
    val signatureAssetKey: String,
    val pageIndex: Int,
    val boundsNormalized: NormalizedRect,
    val rotationDegrees: Float = 0f,
)

enum class CompressionPreset(val targetDpi: Int, val jpegQuality: Int) {
    HIGH_QUALITY(200, 85), BALANCED(150, 70), SMALLER_FILE(100, 50),
}

data class EncryptionConfig(
    val userPassword: PdfPassword,
    val ownerPassword: PdfPassword,
    val allowPrinting: Boolean = true,
    val allowCopyingText: Boolean = true,
)

data class WatermarkConfig(
    val text: String,
    val opacity: Float = 0.25f,
    val angleDegrees: Float = 45f,
    val fontSizePt: Float = 48f,
    val argbColor: Int = 0xFF666666.toInt(),
    val pageIndices: Set<Int>? = null, // null = all pages
)

/** Type-safe navigation routes (wired exclusively in :app). */
sealed interface QuireRoute {
    @Serializable data object Home : QuireRoute
    @Serializable data object Settings : QuireRoute
    @Serializable data class Viewer(val uriString: String, val initialPageIndex: Int = 0) : QuireRoute
    @Serializable data class ImagesToPdf(val initialImageUris: List<String> = emptyList()) : QuireRoute
    @Serializable data object TextToPdf : QuireRoute
    @Serializable data class PageOrganizer(val uriString: String) : QuireRoute
    @Serializable data object MergePdfs : QuireRoute
    @Serializable data class SplitPdf(val uriString: String? = null) : QuireRoute
    @Serializable data class CompressPdf(val uriString: String? = null) : QuireRoute
    @Serializable data class SecurityTools(val uriString: String? = null) : QuireRoute
    @Serializable data class WatermarkTool(val uriString: String? = null) : QuireRoute
}
```

### 3.2 `:core:common` — SAF, Source Resolution & 3-Class Staging Contracts (Agent 02)

```kotlin
package com.quire.pdf.core.common

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.quire.pdf.core.model.*
import kotlinx.coroutines.CoroutineDispatcher
import java.io.Closeable
import java.io.File

interface QuireDispatchers {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}

data class UriAccess(
    val canRead: Boolean,
    val canWrite: Boolean,
    val hasPersistedReadGrant: Boolean,
    val hasPersistedWriteGrant: Boolean,
    val isTemporaryGrant: Boolean,
)

interface SafUriHelper {
    fun inspectAndPersistIfGranted(uri: Uri, intentFlags: Int): UriAccess
    fun inspectAccess(uri: Uri): UriAccess
    fun queryDisplayName(uri: Uri): String
    fun queryFileSizeBytes(uri: Uri): Long?
    fun queryVersionHint(uri: Uri): String?
}

/** Opaque seekable read handle; always closed by the owning engine session. */
interface ResolvedPdfSource : Closeable {
    val sourceUri: Uri
    val displayName: String
    val byteSize: Long?
    val isSpooledCopy: Boolean
    fun openSeekableDescriptor(): ParcelFileDescriptor
}

interface PdfSourceResolver {
    suspend fun resolveSeekable(
        uri: Uri,
        onProgress: (PdfOperationProgress) -> Unit = {},
    ): QuireResult<ResolvedPdfSource>
}

/** Owns the 3-class local directories and durable pending-output lifecycle. */
interface StagingAndPendingStore {
    fun scratchDir(): File
    fun thumbnailsDir(): File
    fun signaturesDir(): File
    fun allocatePartFile(prefix: String = "quire"): File
    suspend fun promoteValidatedPart(
        partFile: File,
        suggestedFileName: String,
        pageCount: Int,
        operationLabel: String,
        warnings: List<String> = emptyList(),
    ): QuireResult<PendingPdfOutput>
    suspend fun listPendingOutputs(): List<PendingPdfOutput>
    suspend fun exportPendingToUri(
        pendingId: String,
        destinationUri: Uri,
        onProgress: (PdfOperationProgress) -> Unit = {},
    ): QuireResult<Long>
    suspend fun discardPending(pendingId: String)
    suspend fun cleanupStartupOrphans(): Int
    suspend fun calculateDisposableCacheBytes(): Long
    suspend fun clearDisposableCaches(): Long
}
```

### 3.3 `:core:pdf-engine` — Separated Read & Mutation Contracts (Agents 04 & 05)

```kotlin
package com.quire.pdf.core.pdfengine

import android.graphics.Bitmap
import android.net.Uri
import com.quire.pdf.core.common.ResolvedPdfSource
import com.quire.pdf.core.model.*
import java.io.Closeable

typealias ProgressSink = (PdfOperationProgress) -> Unit

data class RenderTarget(val targetWidthPx: Int, val maxPixels: Int = 4_096 * 4_096)

/** Active per-document read session; owns PdfRenderer + per-session Mutex. */
interface PdfReadSession : Closeable {
    val info: PdfDocumentInfo
    suspend fun getPageInfo(pageIndex: Int): QuireResult<PdfPageInfo>
    suspend fun renderPage(pageIndex: Int, target: RenderTarget): QuireResult<Bitmap>
    suspend fun search(query: String, onProgress: ProgressSink = {}): QuireResult<List<PdfSearchMatch>>
    suspend fun extractOutline(): QuireResult<List<PdfOutlineItem>>
}

interface PdfReadEngine {
    suspend fun openSession(
        source: ResolvedPdfSource,
        password: PdfPassword? = null,
    ): QuireResult<PdfReadSession>
    suspend fun renderCoverThumbnail(source: ResolvedPdfSource, targetWidthPx: Int = 280): QuireResult<Bitmap>
}

interface PageRangeParser {
    fun parse(expression: String, totalPages: Int): QuireResult<List<Int>>
    fun parseIntoGroups(expression: String, totalPages: Int): QuireResult<List<List<Int>>>
    fun splitEveryN(totalPages: Int, chunkSize: Int): QuireResult<List<List<Int>>>
}

/** Isolated mutation adapter; always outputs validated PendingPdfOutput (never modifies source). */
interface PdfMutationEngine {
    suspend fun createFromImages(request: ImagesToPdfRequest, onProgress: ProgressSink = {}): QuireResult<PendingPdfOutput>
    suspend fun createFromText(request: TextToPdfRequest, onProgress: ProgressSink = {}): QuireResult<PendingPdfOutput>
    suspend fun stampSignatures(
        sourceUri: Uri,
        stamps: List<SignatureStampSpec>,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
    suspend fun organizePages(
        sourceUri: Uri,
        pageSpecs: List<PageTransformSpec>,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
    suspend fun merge(
        sourceUris: List<Uri>,
        passwordsByIndex: Map<Int, PdfPassword> = emptyMap(),
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
    suspend fun split(
        sourceUri: Uri,
        pageGroups: List<List<Int>>,
        baseFileName: String,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<List<PendingPdfOutput>>
    suspend fun compress(
        sourceUri: Uri,
        preset: CompressionPreset,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
    suspend fun encrypt(
        sourceUri: Uri,
        config: EncryptionConfig,
        existingPassword: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
    suspend fun decrypt(
        sourceUri: Uri,
        currentPassword: PdfPassword,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
    suspend fun stripMetadata(
        sourceUri: Uri,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
    suspend fun applyWatermark(
        sourceUri: Uri,
        config: WatermarkConfig,
        password: PdfPassword? = null,
        onProgress: ProgressSink = {},
    ): QuireResult<PendingPdfOutput>
}
```

### 3.4 Page Indexing & Coordinate Conventions
* **Page Numbers:** 0-based everywhere in `:core:*` and ViewModels; convert to 1-based (`index + 1`) strictly at the Compose UI boundary.
* **Coordinates:** UI overlays use normalized `[0f..1f]` top-left coordinates (`NormalizedRect`). PDF mutation code uses PDF points (1/72 inch, bottom-left origin) adjusted for `cropBox` and `page.rotation` (`0/90/180/270`) via a single tested `PageCoordinateMapper`.

---

## 4. R8 Shrinking, Build Guardrails & UI Lifecycle

### 4.1 Minimal R8 Policy (No Blanket Keep Rules!)
Do NOT paste broad `-keep class com.tom_roush.pdfbox.** { *; }` rules upfront—they disable R8 tree-shaking and bloat the release APK. Start with minimal targeted keep rules (e.g., `PDFBoxResourceLoader`, `QuireRoute` serialization, dynamic `Provider` subclasses required by AES-256), then run the **Release Smoke Test Matrix** in Wave 0 and Wave 5 to add ONLY empirically needed rules!

### 4.2 Custom Gradle Guardrail Tasks (Owned by Agent 01)
1. **`verifyNoInternetPermission`:** Parses merged Debug AND Release manifests; fails if `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `AD_ID`, `ACCESS_ADSERVICES_*`, or `MANAGE_EXTERNAL_STORAGE` appear. (Treat `tools:node="remove"` as a safety net only—always investigate and eliminate the offending transitive dependency!)
2. **`verifyForbiddenSdkDependencies`:** Walks resolved Debug & Release runtime classpaths; prints full dependency path and fails on banned network/telemetry/ad/billing/remote-OCR families.
3. **`verifyNoRemoteLoadingCode`:** Scans production sources for forbidden HTTP clients, remote WebView loads, and remote asset loaders.
4. **`verify16KbSupport`:** Audits packaged APK ZIP alignment and `2**14` ELF `LOAD` alignment for every bundled `.so` (explicitly reporting *"0 native libraries"* if none exist).

### 4.3 Android 15+ UI & Lifecycle Ownership
* `MainActivity` owns `enableEdgeToEdge()`, system bar styling, Predictive Back, `FLAG_SECURE` toggle observation, and `ACTION_VIEW`/`ACTION_SEND`/`ACTION_SEND_MULTIPLE` intent routing.
* Feature screens consume passed `WindowInsets` (`safeDrawing`, `ime`) and export pure entry composables + navigation callbacks.
* GPU Dark Smart-Invert & Sepia `RenderEffect` applies strictly to the **PDF page surface node**, never the parent scaffold or toolbars.
* On startup, clean abandoned `.part` and stale disposable spools automatically; if valid durable pending outputs exist in `noBackupFilesDir/pending/`, surface a non-intrusive recovery banner (*"Resume unsaved export / Discard"*).
