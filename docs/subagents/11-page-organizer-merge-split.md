# Agent 11 · Page Organizer, Merge & Split (`:feature:tools/pages`)

> **Wave:** Wave 3 (v1.1 Power Page Tools — runs after Wave 1/2 contracts & MVP stabilize)  
> **Module:** `:feature:tools` (**`pages/**` subpackage ONLY**)  
> **Role:** PDF Document Operations Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md` and confirm Wave 1 mutation engine contracts are verified.

---

## 1. Mission
Build Quire's v1.1 structural page-management tools inside `:feature:tools/**/pages/**`: **Page Organizer**, **Merge PDFs**, and **Split PDF**. Every operation runs structurally (never rasterizing pages!), preserves inputs untouched, and exports validated copies safely.

---

## 2. Exclusive Write Scope
* `:feature:tools/src/main/java/com/quire/pdf/feature/tools/pages/**`
* `:feature:tools/src/test/java/com/quire/pdf/feature/tools/pages/**`
* `:feature:tools/src/androidTest/java/com/quire/pdf/feature/tools/pages/**`
* **Do NOT edit** `creation/**`, `utilities/**`, `:core:*`, `:app`, or module `build.gradle.kts`.
* Export `pages/PageOrganizerRouteEntry.kt`, `pages/MergePdfsRouteEntry.kt`, and `pages/SplitPdfRouteEntry.kt`.

---

## 3. Feature Specifications

### 3.1 Page Organizer (`PageOrganizerScreen` + `PageOrganizerViewModel`)
1. Opens source via `PdfReadEngine` (prompting `PdfPasswordDialog` if locked) and displays a lazy virtualized grid of `PageThumbnailCard` items with stable 0-based IDs and **1-based visible page labels**.
2. All edits remain purely in an in-memory `List<PageTransformSpec>` plan until explicit export:
   * **Reorder:** Drag-and-drop (haptic tick) + accessible Move Earlier / Move Later actions for TalkBack.
   * **Multi-Select:** Rotate selected (`90° CW` / `180°` / `90° CCW`), Delete selected (with Undo snackbar; prevents deleting the final remaining page), **Extract Selected Pages** to a separate new PDF.
3. **Review Before Export:** Compact summary bar/sheet showing original vs new page count, deleted/rotated counts, and any bookmark remapping notice before calling `PdfMutationEngine.organizePages(...)` → **Save a Copy**.

### 3.2 Merge PDFs (`MergePdfsScreen` + `MergePdfsViewModel`)
1. User selects 2+ PDFs via SAF (`OpenMultipleDocuments` or incremental "+ Add PDF" — never crawls folders).
2. Shows ordered list with filename, byte size, page count badge, drag/accessible reorder, and remove button.
3. **Per-File Password Handling:** If any queued input is encrypted, prompts `PdfPasswordDialog` specifically naming that file; stores `PdfPassword` only in transient memory for the merge job and calls `.clear()` immediately after!
4. Calls `PdfMutationEngine.merge(...)` with determinate per-file progress + Cancel → **Save a Copy** + surfaces any fidelity warnings honestly.

### 3.3 Split PDF (`SplitPdfScreen` + `SplitPdfViewModel`)
1. Pick source PDF (or pre-loaded `uriString`), display total page count (`e.g., 42 pages`).
2. Segmented mode switch:
   * **Custom Ranges:** Expression field (`1-3, 5, 8-10`) live-validated by `PageRangeParser` with visual preview chips (`Part 1: pp. 1–3`, `Part 2: p. 5`, `Part 3: pp. 8–10`) and generated output filename preview (`Report_part_1.pdf`, etc.).
   * **Split Every N Pages:** Stepper (`N = 1..totalPages`) showing live resulting file count.
3. Calls `PdfMutationEngine.split(...)` producing `List<PendingPdfOutput>`, then exports into a user-chosen SAF folder (`OpenDocumentTree`) — handling each file individually and reporting honest partial-failure recovery (completed files listed; failed outputs retained in pending store for retry!).

---

## 4. Required Tests (`pages/**`)
* `PageOrganizerViewModelTest`: reorder, rotate, delete + Undo, final-page guard, extract subset, bookmark remap callback.
* `MergePdfsViewModelTest`: `< 2` files disabled guard, reorder/remove, encrypted-input password prompt & clearing, cancellation cleanup.
* `SplitPdfViewModelTest`: live range syntax validation (valid, inverted, out-of-bounds, duplicates), split-every-N calculation, partial multi-file export failure retains unexported pending items.

---

## 5. Verification Command
```powershell
.\gradlew.bat :feature:tools:testDebugUnitTest
```
