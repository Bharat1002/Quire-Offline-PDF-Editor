# Agent 08 · PDF Viewer & Smooth Reading Experience (`:feature:viewer/reader`)

> **Wave:** Wave 2 (Parallel MVP with Agents 07, 09, 10)  
> **Module:** `:feature:viewer` (**`reader/**` subpackage ONLY**)  
> **Role:** Android Compose PDF Viewer Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md`, `docs/spikes/FEASIBILITY_DECISIONS.md`, and confirm Wave 1 gates passed.

---

## 1. Mission
Build Quire's smooth, memory-bounded, 60/120 Hz Android 15+ PDF reading experience inside `:feature:viewer/**/reader/**` on top of `PdfReadEngine` / `PdfReadSession` (or the Wave 0-approved `androidx.pdf` adapter behind it). Agent 09 owns annotations and signature overlays; this agent owns reading, zoom, caching, search, TOC/bookmarks, and the clean coordinate bridge.

---

## 2. Exclusive Write Scope
* `:feature:viewer/src/main/java/com/quire/pdf/feature/viewer/reader/**`
* `:feature:viewer/src/test/java/com/quire/pdf/feature/viewer/reader/**`
* `:feature:viewer/src/androidTest/java/com/quire/pdf/feature/viewer/reader/**`
* **Do NOT edit** `annotation/**`, `:core:*`, `:app`, or module `build.gradle.kts`.
* Export `reader/ViewerReaderPane.kt`, `reader/ViewerReaderViewModel.kt`, and `reader/ViewerCoordinateBridge.kt` so Agent 09's overlays plug cleanly into the Coordinator's `ViewerScreen.kt` shell.

---

## 3. Core Reading & Performance Requirements

### 3.1 Lazy Rendering & Byte-Capped Memory Cache
1. Continuous vertical scrolling (`LazyColumn` with stable `key = { pageIndex }`), rendering **only visible pages + a small prefetch window (±1 page)**.
2. Cancel stale render requests immediately when the user flings past pages.
3. Maintain a **byte-capped** `LruCache<PageCacheKey, Bitmap>` (derived conservatively from `ActivityManager.memoryClass` with a hard ceiling + `onTrimMemory` eviction); **never call `Bitmap.recycle()`** while a Compose `ImageBitmap` may still reference it.
4. Never hold live `PdfRenderer` or `PdfRenderer.Page` objects in ViewModels or Composables.
5. **1-Based UI / 0-Based Engine:** Display `Page 12 / 48` (1-based) in tabular monospace pills and Jump-to-Page dialogs; keep `pageIndex` 0-based everywhere internally.

### 3.2 Zoom, Coordinates & Reading Modes
* Support fit-width, pinch-to-zoom, and double-tap zoom without fighting vertical scroll.
* Keep viewport anchor stable when re-rendering a visible page at higher zoom scale; enforce `RenderTarget.maxPixels` so giant pages never trigger OOM.
* Export `ViewerCoordinateBridge`: maps screen pointer offsets (`Offset`) ↔ page-relative `[0f..1f]` `NormalizedRect` coordinates accounting for viewport size, pan, zoom, and page aspect ratio so Agent 09 overlays align accurately across every zoom/rotation state.
* **Page-Only GPU Reading Modes:** Apply `Modifier.applyPageReadingMode(uiState.readingMode)` from `:core:ui` strictly to the **page surface node** (never tinting TopBar, search pill, or bottom controls!).
* Single-tap distraction-free immersive toggle hiding/restoring chrome smoothly via `ImmersiveSystemBarsEffect` without breaking scrolling or accessibility.

### 3.3 Search, Outline, Bookmarks & Password Flow
* **Local Text Search:** Debounced query input; cancels previous search immediately; displays match count (`3 / 14`), next/prev navigation, and highlighted match bounds (drawn over page coordinates). If `info.supportsTextSearch == false` (scanned PDF), clearly states *"Text search unavailable on image-only PDFs"*.
* **TOC & Bookmarks Sheet:** Dual-tab modal sheet displaying `extractOutline()` tree (when present) and reactive `BookmarkRepository.observeBookmarks(uri)` + quick bookmark star toggle in TopBar.
* **Password & Revoked URI States:** Prompts `PdfPasswordDialog` on `PdfError.PasswordRequired` / `InvalidPassword` (clearing secret state after submission); surfaces clean recovery on `PermissionRevoked` or `CorruptedDocument`.
* **Resume Last Page:** Restores `initialPageIndex` (or Room `lastReadPageIndex`) on load and debounces page-change writes (`500 ms`) to `RecentDocumentRepository`.

### 3.4 Lifecycle Hygiene
* Close `PdfReadSession` cleanly in `ViewModel.onCleared()` and when switching documents; avoid holding file descriptors open indefinitely if the app is backgrounded/stopped (reopen seamlessly when permission remains valid).
* Survive configuration changes (rotation, dark/light switch, split-screen resize) preserving current page and reading mode.

---

## 4. Required Tests (`reader/**`)
* `ViewerReaderViewModelTest`: initial load + resume last page, debounced Room update, password retry flow, search cancellation on rapid query changes, bookmark toggle, revoked URI error state.
* `ViewerCoordinateBridgeTest`: round-trip screen ↔ normalized page coordinates across 1x/2x/4x zoom, pan offsets, portrait & landscape pages.
* Memory-bound test verifying `LruCache` byte cap holds across simulated 500-page rapid scroll.

---

## 5. Verification Command
```powershell
.\gradlew.bat :feature:viewer:testDebugUnitTest
```
