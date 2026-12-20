# Agent 12 · Advanced PDF Utilities (`:feature:tools/utilities`)

> **Wave:** Wave 4 (v1.2 File Utilities — runs after Wave 3 & PDFBox AES/compression spike sign-off)  
> **Module:** `:feature:tools` (**`utilities/**` subpackage ONLY**)  
> **Role:** PDF Utility & Security UX Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md` (Sections 1.5, 4.1) and `DECISION_LOG.md` (ADR-008, ADR-011).

---

## 1. Mission
Build Quire's v1.2 offline file utilities inside `:feature:tools/**/utilities/**`: **Offline Compression**, **Password Protect / Unlock**, **Remove Document Metadata**, and **Text Watermark**. Every utility must make honest, accurately scoped claims—never promising guaranteed compression ratios, DRM copy-protection, or forensic erasure.

---

## 2. Exclusive Write Scope
* `:feature:tools/src/main/java/com/quire/pdf/feature/tools/utilities/**`
* `:feature:tools/src/test/java/com/quire/pdf/feature/tools/utilities/**`
* `:feature:tools/src/androidTest/java/com/quire/pdf/feature/tools/utilities/**`
* **Do NOT edit** `creation/**`, `pages/**`, `:core:*`, `:app`, or module `build.gradle.kts`.
* Export `utilities/CompressPdfRouteEntry.kt`, `utilities/SecurityToolsRouteEntry.kt`, and `utilities/WatermarkRouteEntry.kt`.

---

## 3. Feature Specifications

### 3.1 Offline Compression (`CompressPdfScreen` + `CompressPdfViewModel`)
1. Pick source PDF (or pre-loaded `uriString`) and show original file size prominently.
2. Three preset cards backed by `CompressionPreset`: **High Quality (200 DPI)**, **Balanced (150 DPI)**, **Smaller File (100 DPI)** — clearly noting that text stays sharp and selectable (image-only optimization).
3. Step 1 (**Compress**): Calls `PdfMutationEngine.compress(...)` with determinate progress + Cancel, producing a validated `PendingPdfOutput`.
4. Step 2 (**Honest Result Comparison**): Shows exact `Original → Compressed (Saved X%)`. If the PDF is already compact / vector-only and could not be meaningfully shrunk (`compressed >= original`), clearly informs the user instead of silently saving a larger file!
5. Step 3 (**Save a Copy**): Streams the already-staged `PendingPdfOutput` via `StagingAndPendingStore.exportPendingToUri(...)` — zero double-compression! Discards unclaimed pending output if user taps Discard.

### 3.2 Security & Metadata Removal (`SecurityToolsScreen` + `SecurityToolsViewModel`)
Inspects source PDF metadata & encryption state on load, presenting 3 clean tabs:
1. **Password Protect (AES-256):**
   * User password + confirm password + strength indicator (never logged, never persisted, cleared via `PdfPassword.clear()` immediately after mutation!).
   * Optional advisory checkboxes (`Allow Printing`, `Allow Text Copying`) with explicit helper text: *"PDF permission flags are advisory and may be ignored by some viewers."*
2. **Unlock PDF:**
   * Prompts current password, verifies via `PdfMutationEngine.decrypt(...)`, and saves an unlocked copy. Never implies unlocking is possible without a valid password.
3. **Remove Document Metadata:**
   * Displays current detected Info fields (Title, Author, Subject, Keywords, Creator, Producer).
   * One-tap **"Remove Metadata & Save Copy"** (`stripMetadata`) with honest scope note: *"Clears Info and XMP metadata fields. Does not guarantee removal of comments, attachments, or prior incremental revisions."*

### 3.3 Text Watermark (`WatermarkToolScreen` + `WatermarkToolViewModel`)
1. Live miniature single-page preview reflecting: custom text (`CONFIDENTIAL`, `DRAFT`, etc.), Opacity slider (`10%–80%`), Angle (`0° / 30° / 45° / -45°`), Font size, Color chips, and Page Scope (`All`, `Odd`, `Even`, `Custom Range` validated via `PageRangeParser`).
2. Vector overlay via `PdfMutationEngine.applyWatermark(...)` → durable `PendingPdfOutput` → **Save a Copy**.

---

## 4. Required Tests (`utilities/**`)
* `CompressPdfViewModelTest`: preset selection, exact savings percentage display, non-reduction notice when compressed file isn't smaller, cancellation & discard cleanup.
* `SecurityToolsViewModelTest`: password mismatch validation, secret `PdfPassword.clear()` called on completion and error, unlock wrong-password retry, metadata display & strip flow.
* `WatermarkViewModelTest`: empty-text guard, custom range validation, config mapping to `WatermarkConfig`.

---

## 5. Verification Command
```powershell
.\gradlew.bat :feature:tools:testDebugUnitTest
```
