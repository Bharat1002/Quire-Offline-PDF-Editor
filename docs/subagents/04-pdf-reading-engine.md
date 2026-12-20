# Agent 04 · Native PDF Read & Render Engine (`:core:pdf-engine/reader`)

> **Wave:** Wave 1 (Parallel with Agents 02, 03, 05, 06)  
> **Module:** `:core:pdf-engine` (**`reader/**` subpackage ONLY**)  
> **Role:** Android PDF Platform Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md` (Sections 1.3, 3.3, 3.4) and `docs/spikes/FEASIBILITY_DECISIONS.md`.

---

## 1. Mission
Implement Quire's isolated, memory-bounded, 100% offline PDF reading and rendering engine inside `:core:pdf-engine/**/reader/**` backed by Android 15's native `android.graphics.pdf.PdfRenderer` V2 (plus any Wave 0-approved `androidx.pdf` adapter hooks). No Android `PdfRenderer`, `Page`, or `ParcelFileDescriptor` may ever leak outside this subpackage.

---

## 2. Exclusive Write Scope
* `:core:pdf-engine/src/main/java/com/quire/pdf/core/pdfengine/reader/**`
* `:core:pdf-engine/src/test/java/com/quire/pdf/core/pdfengine/reader/**`
* `:core:pdf-engine/src/androidTest/java/com/quire/pdf/core/pdfengine/reader/**`
* **Do NOT edit** `mutation/**`, `:core:model`, `libs.versions.toml`, module `build.gradle.kts`, or feature modules.
* Export `reader/PdfReadEngineFactory.kt` for `:app`'s `QuireAppContainer`.

---

## 3. Technical Requirements

### 3.1 Session Lifecycle & Concurrency Gate
1. Open `PdfReadSession` strictly from a `ResolvedPdfSource` (provided by `:core:common`), using Android 15's `PdfRenderer(pfd, LoadParams.Builder().setPassword(password?.asStringUnsafe()).build())`.
2. **Accurate Concurrency Model:** Android 15 `PdfRenderer` is internally synchronized, **but allows only ONE open `PdfRenderer.Page` at a time**. Guard every `openPage(...)` lifecycle with a per-session `Mutex`: acquire lock → `renderer.openPage(index).use { ... }` → release lock in `finally`.
3. `PdfReadSession.close()` must be idempotent, cancel pending internal work, close `PdfRenderer`, and close `ResolvedPdfSource` (which deletes any pipe-backed spool file).
4. Map `SecurityException` (missing/wrong password) to `PdfError.PasswordRequired` / `PdfError.InvalidPassword`, malformed/empty documents (`pageCount <= 0`) to `PdfError.CorruptedDocument`, and rethrow `CancellationException` cleanly. Never pass raw exception text or URIs to UI.

### 3.2 Memory-Safe Page & Thumbnail Rendering
1. Render **only** the requested page at a time; never retain a document-wide bitmap array.
2. Compute output bitmap dimensions from `page.width`, `page.height`, `RenderTarget.targetWidthPx`, and `RenderTarget.maxPixels` — guarding against integer overflow, zero dimensions, and extreme zoom targets.
3. Fill bitmap with opaque white before calling `page.render(...)` (so transparent PDFs stay legible), honoring `CropBox` and page rotation accurately.
4. Check `ensureActive()` before/after render; never leak partially allocated bitmaps on cancellation.
5. `renderCoverThumbnail(source, targetWidthPx = 280)` renders page 0 promptly and closes immediately.

### 3.3 Text Search, Selection & Capability Reporting
1. Use Android 15 `PdfRenderer.Page.searchText(query)` across pages on `dispatchers.io`, emitting `PdfOperationProgress(PROCESSING_PAGES, page, total)` and checking `ensureActive()` per page so superseded queries cancel instantaneously.
2. Convert returned `PageMatchBounds` rectangles into clamped `[0f..1f]` top-left `NormalizedRect` coordinates matching `ARCHITECTURE.md` Section 3.4.
3. Report explicit capability flags inside `PdfDocumentInfo` (`supportsTextSearch`, `supportsTextSelection`, `formSupport` mapped from `renderer.pdfFormType` — distinguishing `ACROFORM_SUPPORTED` vs `XFA_READ_ONLY`). Never treat image-only scanned PDFs as corrupted!
4. Keep write/mutation operations completely out of `reader/**` (Agent 05 owns mutations).

---

## 4. Required Tests (`reader/**`)
* Valid 1-page, 10-page, rotated, and non-default `CropBox` fixtures.
* Empty, truncated, corrupted, password-protected, and wrong-password fixtures.
* Concurrent coroutines hammering `renderPage` on the same session verify strict single-page serialization with zero `IllegalStateException`.
* Cancellation during open/render/search and repeated `session.close()` calls.
* Extreme zoom/target width caps safely without OOM or integer overflow.

---

## 5. Verification Command
```powershell
.\gradlew.bat :core:pdf-engine:testDebugUnitTest
```
