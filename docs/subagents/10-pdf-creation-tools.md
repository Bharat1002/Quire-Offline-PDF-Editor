# Agent 10 · Images-to-PDF & Notes/Text-to-PDF (`:feature:tools/creation`)

> **Wave:** Wave 2 (Parallel MVP with Agents 07, 08, 09)  
> **Module:** `:feature:tools` (**`creation/**` subpackage ONLY**)  
> **Role:** Android Document Creation Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md` and confirm Wave 1 gates passed.

---

## 1. Mission
Deliver Quire's two strictly offline MVP creation flows inside `:feature:tools/**/creation/**`: **Images to PDF** and **Notes / Text to PDF**. Keep workflows uncluttered, memory-bounded, cancellable, and routed through `PdfMutationEngine` + durable pending-output **Save a Copy**.

---

## 2. Exclusive Write Scope
* `:feature:tools/src/main/java/com/quire/pdf/feature/tools/creation/**`
* `:feature:tools/src/test/java/com/quire/pdf/feature/tools/creation/**`
* `:feature:tools/src/androidTest/java/com/quire/pdf/feature/tools/creation/**`
* **Do NOT edit** `pages/**`, `utilities/**`, `:core:*`, `:app`, or module `build.gradle.kts`.
* Export `creation/ImagesToPdfRouteEntry.kt` and `creation/TextToPdfRouteEntry.kt`.

---

## 3. Detailed Feature Specifications

### 3.1 Images to PDF (`ImagesToPdfScreen` + `ImagesToPdfViewModel`)
1. **Input:** Android System Photo Picker (`PickMultipleVisualMedia`, max 50 items) + optional pre-populated `initialImageUris` from incoming `ACTION_SEND` / `ACTION_SEND_MULTIPLE`. Never requests broad storage permissions.
2. **Format Resilience:** Supports platform-decoded JPEG, PNG, and WebP; handles unsupported RAW/corrupt files cleanly with an inline skipped-file message instead of crashing.
3. **Interactive Staging Grid:**
   * Reorderable thumbnail grid (with accessible move-up/move-down controls alongside drag-and-drop), rendered via downsampled `BitmapFactory` + local cache (zero Coil/network deps).
   * Per-image actions: **Rotate 90° CW**, optional **Crop** (`NormalizedRect`), **Remove**.
4. **Compact Export Controls:**
   * Page Size: `A4`, `Letter`, `Fit to Image`.
   * Margins: `None`, `Small`, `Normal`.
   * Quality slider (`50%–95%`, default `82%`).
5. **Generation & Result Flow:**
   * Dispatches `PdfMutationEngine.createFromImages(request, onProgress)` showing `OperationProgressDialog` with determinate page progress & working **Cancel** button.
   * On `PendingPdfOutput` ready → shows crisp result summary (*page count*, *output size*) with **Save a Copy** (`CreateDocument`), **Open in Quire**, and **Share** (explicit user Sharesheet only).
   * Never mutates source images; discards unclaimed pending output only on explicit discard or export success.

### 3.2 Notes / Text to PDF (`TextToPdfScreen` + `TextToPdfViewModel`)
1. **Focused Editor (No Bloated Word Processor / No WebView):**
   * Document Title + body text editor supporting clean plain text and lightweight formatting (headings, bold/italic, bullet/numbered lists, horizontal dividers).
   * Compact formatting bar above IME (`imePadding()`) + optional **Preview** tab.
2. **Unicode & Indic Script Fidelity:**
   * Uses Android's native text shaping stack (`PdfDocument` + `StaticLayout` via `PdfMutationEngine.createFromText`) supporting English, Unicode, Gujarati, Devanagari, and other Indic scripts cleanly with zero remote font downloads!
3. **Options & Export:** Page size (`A4` / `Letter`), Margins (`Small` / `Normal`), determinate progress + Cancel, durable `PendingPdfOutput` → **Save a Copy** / **Open in Quire**.

---

## 4. Required Tests (`creation/**`)
* `ImagesToPdfViewModelTest`: initial intent URIs, add/reorder/rotate/crop/remove, empty-list guard, cancellation mid-creation, pending-output export retry on SAF failure.
* `TextToPdfViewModelTest`: blank-input validation, formatting helper insertion, export dispatch & progress updates, cancellation handling.

---

## 5. Verification Command
```powershell
.\gradlew.bat :feature:tools:testDebugUnitTest
```
