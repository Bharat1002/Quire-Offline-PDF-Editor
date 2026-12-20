# Quire — Wave 0 Feasibility Spike Decisions

> **Status:** In Verification (Wave 0 — 20 December 2026)  
> **Owner:** Foundation & Build Architect (Agent 01)  
> **Reference:** [DECISION_LOG.md](../../DECISION_LOG.md) · [docs/PLATFORM_AND_LIBRARY_REVIEW.md](../PLATFORM_AND_LIBRARY_REVIEW.md)

| Candidate / Area | Version / Platform API | Tested Requirements | Native `.so` / 16 KB Status | License | Decision | Rationale & Notes |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Native `PdfRenderer` V2** | Android 15 (API 35) / API 36 SDK | Password `LoadParams`, `searchText`, `selectContent`, `pdfFormType`, one-open-page `Mutex` gate, pipe-backed SAF spooling | `0` app `.so` (OS Mainline PDFium) | Android Platform | **ACCEPT** | Zero APK size overhead, native PDFium quality, thread-safe with per-session page gate. Default `PdfReadEngine` implementation. |
| **Jetpack `androidx.pdf` (`pdf-compose` / `pdf-ink`)** | `1.0.0-beta01` (`@ExperimentalPdfApi`) | `EditablePdfViewerFragment` requires `@RequiresExtension(S, 18)`; Compose module tracks newer compileSdk/AGP constraints | Sandboxed service / extension-gated | Apache 2.0 | **DEFER (Keep Adapter Boundary)** | To guarantee 100% reliability on *every* Android 15+ device regardless of OEM Mainline extension 18 rollout and avoid AGP 9.x alpha lock-in, MVP v1.0 uses our own clean Compose `PdfReadEngine` viewer + vector Compose Canvas annotation overlay. Re-evaluate `androidx.pdf` once `1.0.0` stable ships without extension fragmentation. |
| **Jetpack `androidx.ink`** | `1.0.0` stable | Bundles `ink-nativeloader` C++ `.so` binaries | Native `.so` (requires ABI + 16 KB audit) | Apache 2.0 | **DEFER FOR MVP (Pure Compose Vector Ink)** | Pure Kotlin/Compose quadratic-Bezier vector strokes + PDFBox vector path flattening deliver **0 native `.so` files** (100% 16 KB guaranteed, smaller APK, zero native crash surface). Re-evaluate `androidx.ink` in v1.2+ if stylus hardware prediction is requested. |
| **`PDFBox-Android`** | `com.tom-roush:pdfbox-android:2.0.27.0` | Lazy `PDFBoxResourceLoader.init`, disk-backed `MemoryUsageSetting.setupTempFileOnly()`, Images-to-PDF, annotations/signature stamp, organize/merge/split, compress, AES-256, metadata strip, watermark | `0` `.so` (Pure Java + BouncyCastle) | Apache 2.0 | **ACCEPT (Strictly Isolated)** | Only dependency inside `:core:pdf-engine/mutation/**`. Pure Java means zero 16 KB ELF issues. Mitigate Jan 2023 fork age by strict isolation, output validation, malformed-PDF testing, and minimal R8 rules. |
| **Native `android.graphics.pdf.PdfDocument`** | Android Platform | Notes/Text-to-PDF (`StaticLayout` + Unicode/Indic shaping) | `0` `.so` | Android Platform | **ACCEPT** | 0-byte APK impact, crisp vector text, full Android Indic/Unicode text shaping (Gujarati/Devanagari) without bundling custom fonts. |
| **SAF & Pipe-Backed URIs** | Android SAF + `DocumentFile` | Persistent vs temporary grants, seekability probe (`Os.lseek`), streaming spool to `cacheDir/import-spool`, durable `noBackupFilesDir/pending` | `0` `.so` | Android Platform | **ACCEPT** | Never overwrites source PDFs in MVP; always validates locally and exports via **Save a Copy**. |
| **DI / Cleanup / Image Stack** | Manual `QuireAppContainer` + Startup cleanup + `BitmapFactory`/`LruCache` | Zero Hilt, zero WorkManager, zero Coil | `0` `.so` | Kotlin / Platform | **ACCEPT** | Eliminates DI codegen, WorkManager SQLite DB overhead, and image-loader dependencies. |

---

## Measured Wave 0 Baseline (Verified 20 December 2026)

* **Toolchain:** Gradle `8.13`, AGP `8.9.2`, Kotlin `2.1.20`, KSP `2.1.20-1.0.32`, Compose BOM `2025.09.00`, `minSdk = 35`, `compileSdk/targetSdk = 36`.
* **Debug APK (`app-debug.apk`):** `73.54 MB` (unminified debug with full Compose icons + PDFBox/BouncyCastle classes)
* **Release Minified APK (`app-release.apk`, R8 Full Mode):** **`7.76 MB`** (`8,137,998` bytes) — well under the provisional `< 15 MB` stretch goal!
* **Bundled Native `.so` Count (`verify16KbSupport`):** `4` tiny official AndroidX entries (`libandroidx.graphics.path.so` 10 KB & `libdatastore_shared_counter.so` 7 KB for `arm64-v8a` and `x86_64`), all `STORED` uncompressed. Zero third-party native `.so` binaries!
* **Network Permissions (`verifyNoInternetPermission`):** **PASS** — `0` forbidden permissions in both Debug & Release merged manifests.
* **Forbidden SDK Dependencies (`verifyForbiddenSdkDependencies`):** **PASS** — `0` violations across `165` debug / `159` release resolved components.
* **Remote Loading Source Scan (`verifyNoRemoteLoadingCode`):** **PASS** — `0` violations.
