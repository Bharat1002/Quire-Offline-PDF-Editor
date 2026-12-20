# Agent 05 · PDF Mutation Engine & Validation (`:core:pdf-engine/mutation`)

> **Wave:** Wave 1 (Parallel with Agents 02, 03, 04, 06)  
> **Module:** `:core:pdf-engine` (**`mutation/**` subpackage ONLY**)  
> **Role:** PDF File Format & Processing Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md` (Sections 1.3, 1.4, 3.3, 4.1) and **`docs/spikes/FEASIBILITY_DECISIONS.md`**.

---

## 1. Mission
Implement Quire's isolated, disk-backed, validated PDF creation and manipulation engine inside `:core:pdf-engine/**/mutation/**`. Use ONLY libraries approved by Wave 0's feasibility report (`PDFBox-Android` candidate + native Android `PdfDocument`). Never modify source PDFs, preserve vector content whenever possible, and validate every output before promoting it to durable pending storage.

---

## 2. Exclusive Write Scope
* `:core:pdf-engine/src/main/java/com/quire/pdf/core/pdfengine/mutation/**`
* `:core:pdf-engine/src/test/java/com/quire/pdf/core/pdfengine/mutation/**`
* `:core:pdf-engine/src/androidTest/java/com/quire/pdf/core/pdfengine/mutation/**`
* **Do NOT edit** `reader/**`, `:core:model`, `libs.versions.toml`, module `build.gradle.kts`, or feature modules.
* Export `mutation/PdfMutationEngineFactory.kt` and `mutation/DefaultPageRangeParser.kt`.

---

## 3. Non-Negotiable Safety & Correctness Rules
1. **Verify Wave 0 Sign-Off First:** Confirm exact pinned library version, `MemoryUsageSetting` disk-scratch overload, and Image-to-PDF engine verdict (`PdfDocument` vs `PDFBox`) from `docs/spikes/FEASIBILITY_DECISIONS.md`.
2. **Lazy Initialization:** Initialize `PDFBoxResourceLoader.init(appContext)` inside a synchronized `PdfBoxInitializer` on `dispatchers.io` only when a PDFBox method runs—NEVER at app startup.
3. **Never Overwrite Source:** Read via `PdfSourceResolver`, write exclusively to `StagingAndPendingStore.allocatePartFile(...)`, validate, and call `promoteValidatedPart(...)` returning an opaque `PendingPdfOutput`.
4. **Disk-Backed Scratch & Resource Cleanup:** Always configure PDFBox scratch to `StagingAndPendingStore.scratchDir()`, close every `PDDocument`/stream in `.use {}`, check `ensureActive()` per page/image, rethrow `CancellationException`, and delete partial `.part` files on failure/cancel.
5. **Preserve Vectors & Report Fidelity Warnings:** Never default to rasterizing whole pages. When an operation cannot preserve an advanced feature (e.g., XFA or complex structure tags), populate `QuireResult.Success.warnings` honestly rather than silently dropping data.

---

## 4. Operations & Validation Scope

### 4.1 `DefaultPageRangeParser : PageRangeParser` (Pure Kotlin)
* Parses 1-based expressions (`"1-3, 5, 8-12"`) into 0-based indices (`[0,1,2,4,7,8,9,10,11]`).
* Rejects empty strings, inverted ranges (`5-2`), zero/negative/out-of-bounds indices, and overlapping duplicates (unless explicitly requested) with `PdfError.InvalidPageRange`.
* Implements `parseIntoGroups` and `splitEveryN`.

### 4.2 `PageCoordinateMapper` (Shared Tested Geometry)
* Converts UI top-left normalized `[0..1]` `NormalizedRect` to PDF bottom-left point rectangles accounting for `page.cropBox` and `page.rotation` (`0/90/180/270`).

### 4.3 Output Validator (`PdfOutputValidator`)
Before calling `promoteValidatedPart(...)`, verifies:
* `.part` exists, length `> 0`, starts with `%PDF-`.
* Reopens cleanly (using supplied new password if encrypted) without loading entire file into RAM, and confirms expected `pageCount >= 1` (and fails with `PdfError.OutputValidationFailed` otherwise).

### 4.4 Operations by Release Wave
* **MVP (v1.0):**
  * `createFromImages`: EXIF-corrected, `inSampleSize`-downsampled decoding (bounding max edge so 50–100 MP photos never OOM), explicit white background behind alpha PNGs, `A4`/`Letter`/`Fit`, margins, quality, progress + Cancel.
  * `createFromText`: Native Android `PdfDocument` + `StaticLayout` with clean margins, pagination without splitting glyphs/lines, headings/bold/italic/lists, and full Unicode/Indic script shaping (Gujarati, Devanagari, etc.).
  * `stampSignatures`: Embeds saved transparent PNG (`LosslessFactory` / alpha-safe) via `PageCoordinateMapper` + `PDPageContentStream(..., AppendMode.APPEND, true, true)`. Explicitly a **visual signature stamp**.
  * Annotation/ink flattening helper (if Wave 0 spike selects Compose/Ink overlay + PDFBox flattening instead of `EditablePdfViewerFragment`).
* **v1.1:**
  * `organizePages`: Reorder, rotate (`0/90/180/270` additive), delete, extract without rasterization; returns page-remapping metadata when useful.
  * `merge`: Multi-PDF structural merge supporting per-input `PdfPassword` map (clearing passwords after use!).
  * `split`: Splits into multiple validated `PendingPdfOutput`s using `pageGroups`.
* **v1.2:**
  * `compress`: Image-only downsampling & JPEG re-encoding above `preset.targetDpi` while preserving vector text, paths, masks, and transparency. Never silently outputs a larger file than input!
  * `encrypt` / `decrypt`: Verified AES-256 revision tested against independent readers; clears `PdfPassword` instances after use; never logs secrets.
  * `stripMetadata`: Clears `PDDocumentInformation` fields + XMP catalog metadata stream (adds honest warning that attachments/comments/incremental revisions may remain).
  * `applyWatermark`: Vector diagonal transparent text (`PDExtendedGraphicsState` + standard Helvetica Bold — 0 bundled font bloat!).

---

## 5. Required Tests (`mutation/**`)
* `PageRangeParserTest` & `PageCoordinateMapperTest` (all 4 rotations + non-zero `CropBox` origin!).
* `PdfMutationEngineTest` across synthetic fixtures: images-to-PDF (EXIF/transparency/huge dimensions), text-to-PDF (long multi-page + Indic/Unicode scripts), signature stamp, organize/merge/split, compress (vector preservation + non-growth guard), AES-256 encrypt/decrypt + wrong password, metadata strip, corrupt input, cancellation cleanup (no orphan `.part`), and output reopen validation.

---

## 6. Verification Command
```powershell
.\gradlew.bat :core:pdf-engine:testDebugUnitTest
```
