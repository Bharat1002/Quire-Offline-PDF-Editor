# Quire: Offline PDF Editor — Master Product & Delivery Plan

> **Plan Version:** 3.1 (Canonical Synthesis)  
> **Review Date:** 20 December 2026  
> **Application ID:** `com.quire.pdf`  
> **Platform Baseline:** **Android 15+ Exclusive (`minSdk = 35`, `compileSdk = 36`, `targetSdk = 36`)**  
> **Core Promise:** *Strictly offline, lightweight, fast, and non-destructive PDF reading & editing on Android 15+ — zero accounts, zero ads, zero telemetry, zero app-initiated network access.*  
> **Companion Docs:** [ARCHITECTURE.md](ARCHITECTURE.md) · [DECISION_LOG.md](DECISION_LOG.md) · [docs/PLATFORM_AND_LIBRARY_REVIEW.md](docs/PLATFORM_AND_LIBRARY_REVIEW.md) · [docs/SUBAGENT_RUNBOOK.md](docs/SUBAGENT_RUNBOOK.md)

---

## 1. Product Vision, Brand Identity & Honest Scope

A *quire* is a traditional bookbinding gathering of folded paper sheets—light, tactile, durable, and crafted for focused reading and writing. **Quire: Offline PDF Editor** brings that same quiet craftsmanship to Android 15+ devices without the bloated native bundles, paywalls, ad SDKs, or cloud-sync nag screens common in Play Store PDF apps.

### 1.1 What "PDF Editor" Means in v1.0 (Honest Product Boundaries)
* **Included in v1.0 Editing:** Freehand ink/highlighter markup, text-box annotations, **visual signature stamps**, supported **AcroForm** field filling, and PDF creation from local images/notes.
* **Explicitly NOT in v1.0 (never over-claimed in UI or store copy):**
  * **No arbitrary existing-paragraph text rewriting:** Reflowing existing PDF text streams cleanly is a fundamentally different engine problem.
  * **No cryptographic certificate signing:** A drawn signature is labeled accurately as a **visual signature stamp**, never *"digitally signed"*.
  * **No fake redaction:** Never offer a white-rectangle tool labeled *"Redact"*. True secure redaction removes underlying content streams/objects and requires a dedicated future engineering spec.
  * **No full XFA forms, 3D/multimedia PDFs, or OCR in MVP:** Unsupported XFA forms open cleanly as read-only with an informative notice.

### 1.2 Precise Offline Guarantee
* **Binary Guarantee:** Quire declares **zero** network permissions (`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `AD_ID`, `ACCESS_ADSERVICES_*`), embeds zero HTTP/analytics/ad/cloud/Play-Services-OCR SDKs, and makes zero app-initiated network calls.
* **Honest Platform Disclosure:** Android's system Storage Access Framework (SAF) picker may display cloud-backed providers installed by the user (e.g., Drive, Nextcloud). Those providers are separate apps outside Quire's network boundary; Quire operates strictly locally on the content stream it receives and never uploads or fetches remote assets.
* **Offline-Only System Voices:** Future Read Aloud (Wave 6) strictly filters Android TTS to installed voices where `Voice.isNetworkConnectionRequired == false` and never triggers remote voice downloads.
* **Distribution Model:** Free & Open Source (Apache 2.0 / MIT, Play Store + GitHub/F-Droid/Obtainium compatible) OR paid upfront Play Store app (zero in-app billing/ad SDKs inside the binary).

---

## 2. Android 15+ Platform & Lightweight Dependency Strategy

### 2.1 Platform Baseline
| Setting | Value | Rationale |
| :--- | :--- | :--- |
| **`minSdk`** | `35` (Android 15) | Product requirement; eliminates legacy compat shims and pre-V PDF backports. |
| **`compileSdk` / `targetSdk`** | `36` (Android 16) | Required by Google Play for all new apps & updates since 31 Aug 2026. |
| **AGP Floor** | `8.9.0+` | Required for Android 16 (`compileSdk = 36`) and automatic 16 KB ZIP alignment. |
| **ABIs** | `arm64-v8a` (prod) + `x86_64` (emulator QA) | Modern 64-bit Android 15+ focus; avoids 32-bit bloat. |
| **DI Strategy** | Manual Constructor Injection (`QuireAppContainer`) | **0-byte** runtime/DEX overhead, faster builds, simpler unit tests (ADR-009). |
| **Background Cleanup** | Startup sweep + post-op cleanup + `onTrimMemory` | Eliminates **WorkManager's** extra SQLite DB & background service overhead (ADR-010). |
| **Local Images/Thumbs** | Platform `BitmapFactory` (`inSampleSize`) + byte-capped `LruCache` | Avoids pulling image-loader frameworks & transitive deps for local-only assets (ADR-010). |
| **PDF Reading** | Native Android 15 `PdfRenderer` V2 behind `PdfReadEngine` + **Spike-gated** `androidx.pdf` | 0-byte OS-provided Mainline PDFium engine; `androidx.pdf` evaluated in Wave 0 before locking. |
| **PDF Mutation** | **Spike-gated** `pdfbox-android` (`2.0.27.0`) isolated in `:core:pdf-engine/mutation` | Apache 2.0 structural editing without full-page rasterization; verified for security, AES, and R8 size in Wave 0. |
| **Ink / Drawing** | **Spike-gated** `androidx.ink` (`1.0.0` stable) OR pure Compose Canvas vector strokes | `androidx.ink` ships native `.so` loaders; audited for APK delta & 16 KB alignment in Wave 0. |

> **Toolchain Selection Rule (ADR-013):** Do NOT hardcode stale AGP/Kotlin/Compose/AndroidX versions from earlier drafts. During **Wave 0**, Agent 01 selects a mutually compatible, tested 2026 toolchain, verifies `compileSdk = 36` + release build + feasibility spikes, records exact versions in `gradle/libs.versions.toml` and `docs/BUILD_ENVIRONMENT.md`, and freezes them before Wave 1 begins.

### 2.2 Performance Principles & Provisional Stretch Goals
1. **Bounded Lazy Rendering:** Never decode or hold full-document bitmaps in RAM. Render only the visible page(s) + a small prefetch window (start at ±1 page) scaled to viewport/density/zoom with a hard max-pixel cap (tiling or resolution cap on high zoom).
2. **Byte-Capped Memory Caches:** Separate byte-bounded `LruCache` budgets for thumbnails vs. rendered pages (derived conservatively from `ActivityManager.memoryClass` + hard ceiling + `ComponentCallbacks2.onTrimMemory` eviction). Never call `Bitmap.recycle()` while Compose `ImageBitmap` may still reference it.
3. **Short `PdfRenderer.Page` Lifetimes:** Android 15 `PdfRenderer` synchronizes internally, **but allows only one open `Page` at a time**. Use a per-session gate (`Mutex`), open → render/search → close promptly in `finally`.
4. **Seekable Descriptor + Pipe Spooling:** Probe SAF descriptors for seekability; if a provider returns a pipe, stream to `cacheDir/import-spool/` with fixed-size buffers, free-space check, and cancellation—never `readBytes()`.
5. **Lazy Mutation Engine Initialization:** Never initialize `PDFBoxResourceLoader` in `Application.onCreate()`. Initialize lazily on `Dispatchers.IO` only when a mutation operation runs.
6. **Baseline Profiles + R8 Full Mode (Minimal Keep Rules):** Ship `:baselineprofile` AOT startup/scroll profiles and craft **minimal, empirically tested** R8 keep rules (never blanket `-keep class ... ** { *; }` rules that defeat shrinking!).

#### Provisional Stretch Goals (ADR-012 — Measure First, Freeze After Vertical Slice)
The figures below are **directional stretch goals**, NOT artificial promises before measuring our actual Compose + PDF + Ink release binary on named API 35 & API 36 hardware:

| Metric | Provisional Stretch Goal | Required Baseline Recording |
| :--- | :--- | :--- |
| **`arm64-v8a` Split APK / AAB** | `< 15 MB` split / `< 18 MB` AAB | Measure empty Compose baseline + per-library delta (`PDFBox`, `androidx.pdf`, `androidx.ink`). |
| **Cold Start (TTID)** | `< 450 ms` (mid-range API 35/36) | Macrobenchmark `StartupTimingMetric` (Cold TTID + time to first rendered PDF page separately). |
| **Scroll Frame Pacing** | `60/120 Hz` smooth (`< 1%` overrun) | Macrobenchmark `FrameTimingMetric` during continuous scroll & zoom. |
| **Memory (Home / 100 MB PDF)** | `< 65 MB` Home / `< 180 MB` peak PSS | `dumpsys meminfo` across text-heavy (500p) and scan-heavy (100 MB) fixtures. |
| **16 KB Page Size** | **Hard Gate: 100% compliant** | Verify ZIP alignment + `2**14` ELF `LOAD` alignment for every `.so` + 16 KB emulator boot test. |
| **Zero Network Permissions** | **Hard Gate: 0 permissions, 0 SDKs** | Automated Gradle tasks on debug & release merged manifests + classpath. |

---

## 3. Feature Roadmap (Disciplined Releases)

### Release v1.0 — MVP (Read, Annotate, Sign, Create)
* **Home & Library (`:feature:home`)**
  * Fast landing dashboard: prominent **Open PDF** (SAF), **Recents** (sorted by last opened, no device-wide crawling!), **Favorites**, local filename search, and compact **Quick Tools** grid.
  * Incoming external intents: `ACTION_VIEW`, `ACTION_SEND`, and `ACTION_SEND_MULTIPLE` (handling temporary/read-only URI grants safely without promising permanent Recents persistence if Android denies persistable flags).
  * **Revoked / Unavailable URI Recovery:** Clear *"Choose file again"* or *"Remove from Recents"* (never silently deletes the entry and never deletes the user's external file).
  * **Settings & Privacy Screen:** Theme (System / Light / Dark), Material You Dynamic Color toggle, Default Reading Mode, Keep Screen On, optional `FLAG_SECURE` Recents privacy toggle, cache usage & Clear Cache button, and a **Live Privacy Proof Card** (inspects runtime requested permissions = `0 network permissions`, links to Android *App Info*, and transparently explains SAF external provider boundaries).
* **PDF Reader (`:feature:viewer/reader`)**
  * Smooth continuous vertical reading with lazy rendering, pinch-to-zoom, double-tap zoom, fit-width/fit-page, floating monospace page pill (`12 / 48` — 1-based UI, 0-based engine), Jump-to-Page dialog, and debounced **Resume from Last Page**.
  * Local text search with match counter, next/prev navigation, and highlight bounds (gracefully reporting unavailable search on scanned image-only PDFs).
  * Text selection & copy where supported by the chosen engine; Outline (TOC) & Bookmarks sheet when available; Password prompt + retry for encrypted PDFs.
  * GPU page-only Dark Smart-Invert & Warm Sepia reading modes (applied strictly to the **page surface node**, never tinting UI controls; gated on legibility QA).
* **Annotations, Visual Signatures & Supported Forms (`:feature:viewer/annotation`)**
  * Pen & Highlighter (bounded color/width palette), Text-box annotation, Quire-annotation Eraser, and bounded Undo/Redo session stack.
  * **Offline Visual Signature Pad:** Draw smooth signatures on a local canvas, save transparent PNGs in private `filesDir/signatures/`, place/drag/resize/rotate onto pages, and flatten cleanly into exported PDFs. Explicitly labeled as a visual signature stamp.
  * **Supported AcroForms:** Text fields, checkboxes, radio buttons, dropdowns (capability-checked; unsupported XFA fields cleanly shown as read-only).
  * Unsaved-edit indicator, Predictive Back discard/save confirmation, and **Non-Destructive Save a Copy** via durable `noBackupFilesDir/pending/` staging (preserves output for retry if SAF provider fails!).
* **PDF Creation (`:feature:tools/creation`)**
  * **Images to PDF:** System Photo Picker (`JPEG`/`PNG`/`WebP`, graceful error on unsupported RAW/HEIC), reorder, rotate, optional crop, EXIF correction, downsampled memory-safe decoding, transparent-background white fill policy, `A4` / `Letter` / `Fit-to-Image`, margins, quality, progress + Cancel.
  * **Basic Notes / Text to PDF:** Lightweight local note editor (title, headings, bold/italic, bullet/numbered lists, dividers) rendered to clean vector PDF via native `PdfDocument` + `StaticLayout` (tested with Unicode & Indic scripts like Gujarati/Devanagari; zero WebView, zero remote fonts).

### Release v1.1 — Page Tools (`:feature:tools/pages`)
* **Page Organizer:** Lazy thumbnail grid (1-based labels, 0-based IDs), multi-select, drag-and-drop + accessible move-up/down reorder, 90°/180° rotation, in-memory delete with Undo snackbar, **Extract Selected Pages**, review summary before export, and Bookmark remapping/invalidation.
* **Merge PDFs:** Ordered SAF multi-pick list, per-file password prompt (never stored), structural merge preserving boxes/rotations/bookmarks where supported.
* **Split PDFs:** Explicit ranges (`1-3, 5, 8-10` with live validation & output filename preview) and split-every-N pages, exporting to user-selected SAF folder (`OpenDocumentTree`) with honest per-file partial-failure recovery.

### Release v1.2 — File Utilities & Security (`:feature:tools/utilities` + App Lock)
* **Offline Compression:** Image-only downsampling & JPEG re-encoding (preserving vector text/paths, masks, and transparency), honest size estimate, never silently producing a larger file.
* **Password Protect / Remove:** Verified AES-256 support against independent readers, never logging/persisting passwords, honest UI copy that PDF permission flags are advisory (not DRM).
* **Remove Document Metadata:** Clears Info dictionary & XMP metadata, honestly stating it does not guarantee erasure of attachments, comments, or prior incremental revisions.
* **Text Watermark:** Vector overlay with live single-page preview, opacity, angle, font size, color, and page range.
* **Optional Biometric / Device-Credential App Lock (`:feature:home`):** Protects Recents dashboard via `BiometricPrompt` (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`).

### Release v2.0 / Optional Post-MVP (`Agent 14`)
* **Lightweight Document Scanner:** CameraX capture + platform `Matrix.setPolyToPoly` 4-corner perspective warp + local B&W/Grayscale/Magic Color filters (zero OpenCV; audited for APK & 16 KB impact before merge).
* **Offline Read Aloud (TTS):** Local page text extraction + strictly offline installed voices (`Voice.isNetworkConnectionRequired == false`).
* **Adaptive Tablet / Foldable Polish:** `NavigationRail`, side-by-side TOC/Thumbnails pane, keyboard shortcuts, stylus tuning.

---

## 4. Brand & UX Craft

* **Visual Identity ("Warm Parchment & Ink Slate"):**
  * Defaults to Android Material You Dynamic Color; fallback brand theme uses warm paper surfaces (`#FAF8F5` light / `#111318` dark), deep indigo-slate ink (`#1B2432` / `#E6E1DA`), and terracotta bookmark accents (`#C84B31` / `#E87A64`).
  * Tabular monospace typography (`tnum`) for page counters, file sizes, and page-range fields.
* **Accessibility & Android 15+ System Integration:**
  * `MainActivity` owns `enableEdgeToEdge()`, system bar styling, Predictive Back, and intent routing; feature composables consume passed `WindowInsets` (`safeDrawing`, `ime`) rather than fighting globally.
  * Minimum `48dp` touch targets, TalkBack semantics, font scaling up to `200%`, accessible move-up/down alternatives for drag-and-drop, and reduced-motion respect.

---

## 5. Modular Architecture & 6-Wave Subagent Plan

```text
Quire_Offline_PDF_Editor/
├── build-logic/                  # Gradle convention plugins (Android/Compose/JVM/Guardrails)
├── gradle/libs.versions.toml     # Frozen 2026 toolchain catalog (established in Wave 0)
├── :app                          # MainActivity, QuireAppContainer, NavHost, Intents, Manifest
├── :core:model                   # Pure Kotlin/JVM domain types, errors, progress, routes (0 Android deps)
├── :core:common                  # SAF UriAccess, PdfSourceResolver (pipe spool), 3-class StagingStore
├── :core:database                # Room (Recents, Bookmarks, Signatures), DataStore Prefs, schemas
├── :core:pdf-engine              # reader/** (Agent 04) + mutation/** (Agent 05) — ONLY module with PDFBox
├── :core:ui                      # QuireTheme, shared M3 components, GPU reading mode modifier
├── :core:testing                 # Fakes, synthetic fixture factory, coroutine test rules
├── :feature:home                 # Home, Recents, Favorites, Settings, Privacy Proof, App Lock (Agent 07)
├── :feature:viewer               # reader/** (Agent 08) + annotation/** (Agent 09)
├── :feature:tools                # creation/** (Agent 10) + pages/** (Agent 11) + utilities/** (Agent 12)
└── :baselineprofile              # Macrobenchmark & AOT Baseline Profile generator (Agent 13)
```

```mermaid
flowchart LR
    W0["Wave 0 (Seq)\nAgent 01: Toolchain,\nFeasibility Spikes, Contracts"]
    W1["Wave 1 (5 Parallel)\n02 Common · 03 DB\n04 Read · 05 Mutate · 06 UI"]
    W2["Wave 2 (4 Parallel — MVP)\n07 Home · 08 Viewer\n09 Annotate · 10 Create"]
    W3["Wave 3 (v1.1)\n11 Organizer, Merge, Split"]
    W4["Wave 4 (v1.2)\n12 Compress, Security, Watermark"]
    W5["Wave 5 (Integration + Audit)\nCoordinator :app Wiring\n→ Agent 13 QA, Perf, 16KB, Release"]
    W6["Wave 6 (Optional)\n14 Scanner & Offline TTS"]

    W0 --> W1 --> W2 --> W3 --> W4 --> W5
    W2 -. "MVP v1.0 Release Path" .-> W5
    W5 -. "Post-v1 Branch" .-> W6
```

> **Note:** Notice the fast **MVP v1.0 Release Path**: after Wave 2 completes, the Coordinator can immediately run Wave 5 integration & release hardening to ship **v1.0 MVP**, then follow cleanly with Wave 3 (**v1.1**) and Wave 4 (**v1.2**)!

---

## 6. Milestone Gates & Definition of Done

1. **Milestone 0 (Feasibility Gate — Blocking):** Agent 01 produces `docs/spikes/FEASIBILITY_DECISIONS.md` validating `PdfRenderer` V2, `androidx.pdf`, `androidx.ink`, `PDFBox-Android`, SAF pipe-backed URIs, and baseline empty-app APK size. No `Provisional` ADR becomes production code without sign-off.
2. **Milestone 1 (Foundation Gate):** Gradle sync, `:core:model:test`, `assembleDebug`, `verifyNoInternetPermission`, `verifyForbiddenSdkDependencies`, and source policy scan pass.
3. **Milestone 2 (Core Gate):** Agents 02–06 pass unit/integration tests across fixtures, pipe spooling, crash-safe pending-output retention, cancellation, and cleanup.
4. **Milestone 3 (MVP Gate):** Agents 07–10 + `:app` integration pass end-to-end: open external PDF → read/search → annotate/stamp signature → Save a Copy → reopen cleanly in **Quire AND an independent PDF reader**.
5. **Milestone 4 (Power Tools Gate — v1.1/v1.2):** Agents 11–12 pass positive, negative, cancellation, low-storage, independent-reader, and minified R8 tests.
6. **Milestone 5 (Release Audit Gate):** Agent 13 completes `docs/qa/TEST_MATRIX.md`, `PERFORMANCE_BASELINE.md`, `OFFLINE_PRIVACY_AUDIT.md`, and `RELEASE_AUDIT_REPORT.md` (including 16 KB emulator verification and full Airplane Mode minified Release walkthrough).
