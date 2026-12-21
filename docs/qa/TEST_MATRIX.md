# Quire: Offline PDF Editor — Automated & E2E Test Matrix

> **Updated:** 21 December 2026  
> **Automated Unit Test Result:** **241 / 241 PASSED (0 failures, 0 skipped)** across 37 test suites in 8 modules.

---

## 1. Automated Unit & Robolectric Test Summary (Verified Locally)

Command executed:
```powershell
.\gradlew.bat :core:model:test :core:common:testDebugUnitTest :core:database:testDebugUnitTest :core:pdf-engine:testDebugUnitTest :core:ui:testDebugUnitTest :feature:home:testDebugUnitTest :feature:viewer:testDebugUnitTest :feature:tools:testDebugUnitTest
```

| Module | Test Suites | Tests Run | Passed | Failed | Key Coverage Highlights |
| :--- | :---: | :---: | :---: | :---: | :--- |
| `:core:model` | 1 | 5 | 5 | 0 | Progress fractions, `PdfPassword` redaction/clearing, `NormalizedRect` clamping, rotation cycling, `CompressionOutcome` |
| `:core:common` | 3 | 23 | 23 | 0 | SAF persistent/temporary/revoked grants, seekable & pipe-backed `PdfSourceResolver` (100 MB fixed 64 KB buffer), cancellation cleanup, low-space rejection, mid-stream export failure pending retention, startup orphan sweep |
| `:core:database` | 5 | 20 | 20 | 0 | In-memory Room Recents (preserving favorites & last page, clamping shrunk pages), safe remove without touching source PDF, transactional Bookmarks & page-remap, atomic PNG signature save/delete/rollback, DataStore corruption fallback |
| `:core:pdf-engine` | 10 | 68 | 68 | 0 | 32-coroutine `PdfRenderer` single-open-page stress, overflow-safe `RenderDimensionCalculator`, `SearchBoundsConverter`, cyclic-safe outline extraction, `DefaultPageRangeParser`, `PageCoordinateMapper` (all 4 rotations + CropBox), `PdfOutputValidator`, `HybridPdfMutationEngine` (organize, merge, split, AES-256 encrypt/decrypt, metadata strip, watermark, annotations, non-growth compression, corrupt input, cancellation) |
| `:core:ui` | 3 | 13 | 13 | 0 | 100% `PdfError` privacy-safe mapping, file-size & relative-time formatting, Dark Smart-Invert & Sepia `ColorMatrix` RGB verification |
| `:feature:home` | 2 | 15 | 15 | 0 | Zero startup SAF crawl, search/favorites filtering, SAF pick & temporary intent URI handling, revoked URI recovery, Remove-from-Recents Undo, pending export recovery, Settings Privacy Proof & biometric gating |
| `:feature:viewer` | 5 | 38 | 38 | 0 | Byte-capped `PageBitmapCache` 500-page scroll cap + non-recycling, `ViewportViewerCoordinateBridge` zoom/pan round-trips, debounced page persistence & search cancellation, password retry & clearing, pen/highlighter/text/eraser/undo/redo, tight-cropped transparent PNG signature encoder, failed export pending retry, `XFA_READ_ONLY` notice |
| `:feature:tools` | 8 | 59 | 59 | 0 | Images-to-PDF (50-item cap, reorder/rotate/crop, EXIF `inSampleSize`, cancel), Notes/Text-to-PDF (Unicode/Indic preview & formatting), Page Organizer (final-page guard, delete Undo, extract, bookmark remap), Merge (per-file password clearing), Split (range validation, partial folder failure retention), Compression (non-growth notice), Security (AES-256 & metadata strip), Watermark (scope & config mapping) |
| **TOTAL** | **37** | **241** | **241** | **0** | **100% Pass · 0 Compiler Warnings** |

---

## 2. On-Device / Minified Release E2E Matrix (To Execute on API 35 & API 36 Hardware/Emulators)

| # | Flow / Stress Case | Target Build | Status |
| :---: | :--- | :--- | :---: |
| 1 | Open plain, 500-page text, 100 MB scan, rotated & non-default CropBox PDFs | Minified `app-release.apk` | Pending device |
| 2 | Open AES-256 encrypted PDF: wrong password retry → correct password unlock | Minified `app-release.apk` | Pending device |
| 3 | Open zero-byte, truncated, and renamed `.txt` → `.pdf` (graceful error, no crash) | Minified `app-release.apk` | Pending device |
| 4 | Annotate (pen/highlighter/text) + draw & stamp visual signature on 90° page → **Save a Copy** → reopen in Quire AND independent PDF reader (Chrome / Adobe / Drive PDF Viewer) | Minified `app-release.apk` | Pending device |
| 5 | Create PDF from 10+ camera photos & from Gujarati/Devanagari Notes → verify in independent reader | Minified `app-release.apk` | Pending device |
| 6 | Page Organizer, Merge (with encrypted input), Split into SAF folder, Compress, AES-256 Lock/Unlock, Metadata Strip, Watermark | Minified `app-release.apk` | Pending device |
| 7 | Pipe-backed external `ACTION_VIEW` / `ACTION_SEND` (WhatsApp/Gmail), revoked SAF URI, mid-stream export failure retry, process kill (`adb shell am kill`), rotation & split-screen | Minified `app-release.apk` | Pending device |
| 8 | Android 15 **16 KB page-size emulator** boot & full smoke run | Minified `app-release.apk` | Pending emulator |
| 9 | TalkBack, 48 dp touch targets, 200% font scale, Edge-to-Edge (gesture + 3-button + cutout), Predictive Back | Minified `app-release.apk` | Pending device |
