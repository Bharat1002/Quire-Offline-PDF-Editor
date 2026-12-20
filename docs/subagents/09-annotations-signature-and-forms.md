# Agent 09 · Annotations, Visual Signatures & Supported Forms (`:feature:viewer/annotation`)

> **Wave:** Wave 2 (Parallel MVP with Agents 07, 08, 10)  
> **Module:** `:feature:viewer` (**`annotation/**` subpackage ONLY**)  
> **Role:** PDF Interaction & Compose Canvas Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md`, `DECISION_LOG.md` (ADR-004, ADR-007, ADR-011), and `docs/spikes/FEASIBILITY_DECISIONS.md`.

---

## 1. Mission
Implement Quire's MVP non-destructive inline editing studio inside `:feature:viewer/**/annotation/**`: pen & highlighter markup, text-box annotations, **visual signature pad & placement**, supported AcroForm filling (when approved by Wave 0 spike), undo/redo, and durable **Save a Copy** export flow.

---

## 2. Exclusive Write Scope
* `:feature:viewer/src/main/java/com/quire/pdf/feature/viewer/annotation/**`
* `:feature:viewer/src/test/java/com/quire/pdf/feature/viewer/annotation/**`
* `:feature:viewer/src/androidTest/java/com/quire/pdf/feature/viewer/annotation/**`
* **Do NOT edit** `reader/**`, `:core:*`, `:app`, or module `build.gradle.kts`.
* Export `annotation/AnnotationOverlayHost.kt`, `annotation/AnnotationToolbar.kt`, `annotation/SignaturePadSheet.kt`, and `annotation/AnnotationSessionViewModel.kt`.

---

## 3. Honest Product Boundaries (ADR-011 — Non-Negotiable)
* **Visual Signature Stamp ≠ Digital Certificate:** Always label saved/placed signatures accurately as *"Visual signature stamp"* — NEVER *"Digitally signed"*.
* **No Existing-Text Rewriting:** Text tool adds new overlay text boxes only.
* **No Fake Redaction:** Never offer a white-rectangle tool labeled *"Redact"*.
* **AcroForm Only:** Render interactive form edits only when `PdfDocumentInfo.formSupport == ACROFORM_SUPPORTED` (and approved by Wave 0 spike). Show XFA or unsupported fields cleanly as read-only with an informative banner.
* **Non-Destructive MVP Save (ADR-004):** Always produce a validated `PendingPdfOutput` via `PdfMutationEngine` and export via **Save a Copy** (`CreateDocument`), retaining the pending output if SAF export fails so the user can retry without losing edits!

---

## 4. Tools & Interaction Specifications

### 4.1 Markup & Annotation Overlay (`AnnotationOverlayHost`)
* Consumes `ViewerCoordinateBridge` from Agent 08 so every stroke, text box, and signature placement is stored in **immutable normalized page coordinates (`[0f..1f]`)** — never raw screen pixels and never Compose `Canvas` objects in state models!
* **Pen & Highlighter:** Uses Wave 0-approved `androidx.ink` (`1.0.0` stable) OR pure Compose quadratic-Bezier vector strokes, with a restrained color palette (Ink Black, Navy Blue, Crimson Red, Forest Green; Highlighter Yellow, Mint, Rose) and 3 stroke-width presets.
* **Text Box Annotation:** Tap to place an editable text note box with size/color presets using local system typography (zero remote fonts).
* **Eraser:** Removes Quire-created annotations by ID hit-testing (never pretends to erase original underlying PDF ink).
* **Undo / Redo:** Bounded in-memory command stack scoped to the active editing session; cleanly tracks `hasUnsavedChanges`.
* **Gesture Harmony:** When Edit Mode is OFF, overlay passes 100% of scroll/zoom/TalkBack events straight through to Agent 08's reader. When Edit Mode is ON, supports two-finger pan/zoom while capturing single-finger/stylus drawing.

### 4.2 Offline Visual Signature Pad & Placement (`SignaturePadSheet`)
1. **Saved Signatures Picker:** Lists saved local signatures from `SignatureRepository.observeSignatures()` with preview, delete button, and **"+ Draw Signature"**.
2. **Drawing Canvas:** Tactile white-paper Compose `Canvas` capturing smooth finger/stylus strokes, Ink color (`Black` / `Blue` / `Red`), stroke width, Clear, Undo, and Save → crops tightly to bounding box → encodes transparent PNG → saves via `SignatureRepository.saveSignature(...)` (never logs image bytes!).
3. **Interactive Stamp Placement:** Displays selected signature over target page with drag move, corner resize handles, optional rotation handle, delete, and **Confirm Placement** → produces `SignatureStampSpec`.

### 4.3 Save a Copy & Predictive Back Protection
* Tracks dirty state (`hasUnsavedChanges`); exposes `onRequestExit()` callback so the Coordinator shell intercepts Back (`PredictiveBackHandler`) with `ConfirmDiscardOrSaveSheet` (*Save a Copy* / *Discard* / *Keep Editing*).
* On **Save a Copy**: dispatches commands to `PdfMutationEngine` → receives opaque `PendingPdfOutput` (plus any fidelity `warnings` surfaced honestly!) → triggers `CreateDocument("application/pdf")` → calls `StagingAndPendingStore.exportPendingToUri(pending.id, destUri)`.
* **Zero Data Loss Guarantee:** Does NOT clear edit/pending state until export succeeds or user explicitly discards!

---

## 4. Required Tests (`annotation/**`)
* `AnnotationSessionViewModelTest`: add/erase/undo/redo stroke commands, text boxes, signature stamp queuing, dirty-flag lifecycle, failed SAF export retains pending output for retry, discard clears session.
* Coordinate round-trip tests across zoom levels and all 4 page rotations.
* Form capability gating test: `XFA_READ_ONLY` surfaces read-only notice without crashing.

---

## 5. Verification Command
```powershell
.\gradlew.bat :feature:viewer:testDebugUnitTest
```
