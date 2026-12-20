# Offline-First Android PDF App — Master Development Plan

## 1. Product Vision & Competitive Edge
Most PDF apps on the Google Play Store are bloated with ads, cloud-sync nag screens, subscription paywalls, and hidden analytics. This app's core value proposition is **verifiable, 100% offline privacy** combined with a fast, modern Material 3 experience.

* **The "Zero-Network" Guarantee:** The app will not request `INTERNET` or `ACCESS_NETWORK_STATE` permissions. Users can verify in Android's App Info that the app is physically incapable of transmitting documents or telemetry.
* **Target Audience:** Privacy-conscious users, students, professionals handling sensitive contracts/IDs, and anyone wanting a fast, ad-free PDF utility.
* **Monetization Strategy (Offline-Compatible):**
  * *Option A (Recommended):* **100% Free & Open Source** (builds trust, strong community adoption, great portfolio asset).
  * *Option B:* **Paid Upfront App** on Google Play (Google Play handles licensing/purchase externally; the app binary remains 100% offline).
  * *Note:* In-app purchases (Play Billing) and Ads (AdMob) are intentionally excluded because they require network permissions.

---

## 2. Hard Privacy & Security Architecture
To guarantee zero network leakage—even from transitive third-party dependencies—enforce the following at the build level:

1. **Manifest Permission Stripping (`AndroidManifest.xml`):**
   Explicitly block network permissions during Gradle manifest merging:
   ```xml
   <uses-permission android:name="android.permission.INTERNET" tools:node="remove" />
   <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove" />
   <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" tools:node="remove" />
   ```
2. **Automated CI/Build Verification:** Add a Gradle task or pre-release check that inspects the merged release manifest (`app/build/intermediates/merged_manifests/release/AndroidManifest.xml`) and fails the build if `INTERNET` appears anywhere.
3. **Scoped Storage Only (No `MANAGE_EXTERNAL_STORAGE`):** Use Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT`, `ACTION_CREATE_DOCUMENT`) and persist URI permissions via `takePersistableUriPermission()`. This prevents Play Store policy rejections.
4. **Atomic, Crash-Safe File Writes:** Never overwrite a user's original PDF directly in-place. Always write edits to a temporary file in `context.cacheDir`, verify the output PDF is valid, and then atomically stream/replace the target URI (or offer "Save a Copy").
5. **Temp File Hygiene:** Automatically purge `cacheDir` temporary PDFs and rendered page bitmaps on app exit and via a periodic `WorkManager` cleanup job.

---

## 3. Feature Roadmap

### Phase 1: MVP (v1.0 — Read, Create, Edit)
* **Home & Library:**
  * Clean Material 3 dashboard with **Recents**, **Favorites**, and a **Quick Tools** grid.
  * "Open PDF" via SAF file picker + full support for opening PDFs from external apps (WhatsApp, Gmail, Files) via `ACTION_VIEW` intent filters.
* **PDF Reader:**
  * Smooth vertical/horizontal scrolling, pinch-to-zoom, double-tap zoom.
  * **Night / Reading Modes:** Standard, Dark Mode (smart color inversion), and Sepia.
  * Text search with match highlighting and next/previous navigation.
  * Text selection & copy to clipboard.
  * Table of Contents (Outline) drawer, Jump-to-Page dialog, and automatic "Resume from last page."
* **Inline Editing & Annotation:**
  * Freehand ink drawing (pen, highlighter, adjustable stroke width/color, eraser).
  * Fillable PDF form support (text inputs, checkboxes, radio buttons, dropdowns).
  * **Offline Signature Pad:** Draw and save multiple transparent PNG signatures locally; stamp, resize, and position them onto any PDF page.
* **PDF Creation:**
  * **Images to PDF:** Select multiple images via Android Photo Picker, drag to reorder, rotate/crop, choose page size (A4, Letter, Fit-to-Image) and margins, and export.
  * **Text / Markdown to PDF:** Lightweight built-in editor to write formatted notes/documents and export cleanly to PDF.

### Phase 2: Power Utilities (v1.1)
* **Page Organizer:** Visual thumbnail grid of all pages—drag-and-drop to reorder, rotate (90°/180°), delete, or extract selected pages into a new PDF.
* **Merge & Split:** Combine multiple PDFs into one; split a PDF by custom page ranges (e.g., `1-3, 5, 8-12`) or split every N pages.
* **Offline Compression:** Shrink PDF file size locally by downsampling embedded images and adjusting JPEG compression quality (Low / Medium / High presets).
* **Security & Encryption:** Add or remove password protection (AES-128 / AES-256) and strip PDF metadata (author, creator, timestamps).
* **App Lock:** Optional Biometric (Fingerprint/Face) or PIN lock to protect the Recents list.

### Phase 3: Advanced Offline Features (v1.2+)
* **Offline Document Scanner:** CameraX capture with manual 4-corner perspective crop and local image filters (B&W Document, Grayscale, Magic Color) — *avoiding heavy OpenCV binaries to keep APK size lean*.
* **Read Aloud (TTS):** Extract text locally via PDFBox and read aloud using Android's on-device `TextToSpeech` engine with speed controls.
* **Watermark Tool:** Stamp custom text watermarks (e.g., "CONFIDENTIAL", "DRAFT") with configurable opacity, angle, and font size.

---

## 4. Technical Stack & Architecture

### Recommended 2026 Library Stack (Commercial-Safe Licenses)
> **License Warning:** Avoid `iText` and `MuPDF` unless you intend to open-source your app under AGPL or pay commercial licensing fees.

| Layer | Technology / Library | Purpose & Rationale |
| :--- | :--- | :--- |
| **Language & UI** | **Kotlin + Jetpack Compose** (Material 3) | Fast UI iteration, dynamic colors, edge-to-edge support. |
| **Min / Target SDK** | `minSdk = 28` (Android 9), `targetSdk = 35/36` | Required for modern `androidx.pdf` backport & clean SAF APIs. |
| **Viewer & Inline Editor** | **AndroidX Jetpack PDF (`androidx.pdf`)** | Official Google PDF viewer/editor with `androidx.ink` annotations, text selection, and form filling. |
| **PDF Manipulation Engine** | **Apache PDFBox-Android** (`com.tom-roush:pdfbox-android`) | **Apache 2.0 License**. Handles Merge, Split, Compress, Encrypt/Decrypt, Image-to-PDF, Signatures, and Text Extraction 100% offline. |
| **Thumbnail Rendering** | Android Native **`PdfRenderer`** | Fast, zero-dependency bitmap rendering for the Page Organizer grid. |
| **Local Persistence** | **Room DB + Proto/Preferences DataStore** | Stores Recents (URIs, titles, last-read page, timestamps), Favorites, Bookmarks, and App Settings. |
| **Async & Background** | **Kotlin Coroutines + WorkManager** | Keeps UI thread responsive during heavy PDF operations; shows progress notifications for large merges/compressions. |
| **Dependency Injection** | **Hilt** | Clean, testable dependency graph. |

### Modular Clean Architecture
Structuring the project into distinct Gradle modules makes it significantly easier for AI coding agents (like Antigravity) to work on features without introducing regressions:

```text
├── :app                     # Main entry point, Navigation, Hilt setup, Material 3 Theme, Manifest
├── :core:common             # Coroutine dispatchers, Result wrappers, File/URI helpers
├── :core:database           # Room DB (Recents, Bookmarks, Signatures), DataStore preferences
├── :core:pdf-engine         # Pure Kotlin interfaces + PDFBox-Android implementations (Unit-tested)
├── :core:ui                 # Reusable Compose components, Empty states, Progress dialogs
├── :feature:home            # Recents, Favorites, SAF picker, Quick Tools grid
├── :feature:viewer          # androidx.pdf Viewer/Editor, Search, TOC, Night Mode, Signature Stamp
└── :feature:tools           # Merge, Split, Page Organizer, Compress, Images-to-PDF, Lock/Unlock
```

### Critical Performance & Memory Rules
* **Prevent `OutOfMemoryError`:** Always load PDFs in `PDFBox-Android` using disk-backed scratch memory:
  ```kotlin
  PDDocument.load(inputStream, MemoryUsageSetting.setupTempFileOnly())
  ```
* **Bitmap Recycling:** When generating thumbnails with `PdfRenderer`, downsample bitmaps to exact thumbnail dimensions (e.g., `240x320`) and cache them with an `LruCache` or Coil.
* **Stream Processing:** Never read entire PDFs into `ByteArray` in memory; always stream via `ContentResolver.openInputStream(uri)` and `openOutputStream(uri)`.

---

## 5. UI/UX & Design Guidelines
* **Material 3 & Dynamic Color:** Support Material You dynamic theming on Android 12+ with a clean, neutral fallback palette.
* **Edge-to-Edge:** Full edge-to-edge rendering with proper `WindowInsets` handling so toolbars never overlap system navigation bars.
* **Distraction-Free Reading:** Single-tap toggles full-screen immersive mode (hiding top/bottom bars).
* **Clear Feedback:** Heavy operations (Merge, Compress, Image-to-PDF) must display a determinate progress bar with a **Cancel** button (using coroutine cancellation).

---

## 6. Antigravity Development Workflow
To get the highest code quality when building with Antigravity CLI or Desktop:

1. **Create a Root Rules File (`ARCHITECTURE.md` or `.antigravityrules`):**
   Define your non-negotiable constraints upfront so Antigravity never violates them:
   * *Zero network permissions or network libraries (no Retrofit, OkHttp, Firebase, Analytics).*
   * *All PDFBox operations must run on `Dispatchers.IO` and use `MemoryUsageSetting.setupTempFileOnly()`.*
   * *All file I/O must use SAF `Uri` and `ContentResolver`.*
   * *Every `:core:pdf-engine` use case must include JUnit tests.*
2. **Build Vertically in Small Milestones:**
   * **Milestone 1:** Project scaffold, Gradle version catalog (`libs.versions.toml`), Manifest stripping, Hilt + Room setup, Home screen with SAF picker.
   * **Milestone 2:** `:feature:viewer` with `androidx.pdf`, Night Mode, Search, Last-Read Page persistence, and `ACTION_VIEW` intent handling.
   * **Milestone 3:** `:core:pdf-engine` (Images-to-PDF, Merge, Split, Page Reorder/Delete) + unit tests.
   * **Milestone 4:** Inline annotations (`androidx.ink`), Signature Pad, and Crash-Safe Save/Save-a-Copy.
   * **Milestone 5:** Compress, Encrypt/Decrypt, Markdown-to-PDF, Biometric Lock, and UI polish.
3. **Verify After Every Milestone:** Run `./gradlew testDebugUnitTest` and `./gradlew assembleDebug` before moving to the next milestone.

---

## 7. Testing, QA & Play Store Release Checklist

### Edge-Case Stress Testing
- [ ] **Large Files:** Open, scroll, and compress a 100MB+ / 500+ page PDF on a mid-range/low-RAM emulator.
- [ ] **Corrupted & Malformed PDFs:** Verify graceful error messages instead of crashes.
- [ ] **Encrypted PDFs:** Verify password prompt appears for locked PDFs and handles wrong passwords cleanly.
- [ ] **Revoked URI Permissions:** Handle cases where a user deletes or moves a file from their device after it was added to Recents (show "File not found" and offer to remove from Recents).
- [ ] **Configuration Changes:** Verify screen rotation and dark/light theme switches preserve current page and unsaved annotations.

### Build & Play Store Compliance
- [ ] **R8 / ProGuard:** Enable `isMinifyEnabled = true` and `isShrinkResources = true`; verify `PDFBox-Android` keep rules so release builds don't crash.
- [ ] **Manifest Audit:** Inspect the final merged release manifest to confirm **zero** network permissions.
- [ ] **Data Safety Form:** Declare **"No data collected"** and **"No data shared with third parties."**
- [ ] **Privacy Policy URL:** Host a simple static Privacy Policy (e.g., GitHub Pages) explicitly stating the app operates 100% offline with zero data collection.
- [ ] **Store Listing Assets:** Highlight *"100% Offline • No Ads • No Internet Permission • Private"* in the app title, short description, and feature graphic.