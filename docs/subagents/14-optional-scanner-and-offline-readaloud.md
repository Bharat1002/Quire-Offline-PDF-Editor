# Agent 14 · Optional Post-MVP: Document Scanner & Offline Read Aloud

> **Wave:** Wave 6 (Separate post-v1 branch — NEVER allowed to delay or bloat MVP v1.0!)  
> **Role:** Optional Offline Feature Engineer  
> **Prerequisites:** MVP v1.0 shipped/verified + Coordinator approves explicit `[DECISION_CHANGE_REQUEST]` with APK/16 KB impact before merging.

---

## 1. Mission
Explore and (once approved) build two high-value optional offline features without compromising Quire's lightweight binary, 16 KB compliance, or zero-network guarantee:
1. **Lightweight Offline Document Scanner** (CameraX + platform geometry/filters — **zero OpenCV `.so` bloat**).
2. **Strictly Offline Read Aloud (TTS)** (local text extraction + installed offline voices only).

---

## 2. Exclusive Write Scope
* Separate branch only; exact package paths under `:feature:tools/scanner/**` and `:feature:viewer/readaloud/**` assigned by Coordinator **after** the feasibility memo (`docs/spikes/OPTIONAL_FEATURES_FEASIBILITY.md`) is approved.

---

## 3. Feature Constraints

### 3.1 Lightweight Offline Document Scanner
* **Dependency Gate:** CameraX (`androidx.camera:*`) requires a measured APK size delta + `.so` / 16 KB alignment report before adoption. **No OpenCV** unless explicitly justified and 16 KB verified.
* **Pure Platform Geometry & Filters:**
  * Capture multi-page scans locally into `cacheDir/scratch/`.
  * Interactive 4-corner draggable perspective crop with corner loupe, warped using Android's native `android.graphics.Matrix.setPolyToPoly(...)`.
  * Local filters (*Original*, *B&W Crisp*, *Grayscale*, *Magic Color*) via `ColorMatrix` / AGSL.
  * Hands finalized scan images straight into Agent 10's `ImagesToPdf` pipeline → durable `PendingPdfOutput` → **Save a Copy**.
* **Permission Discipline:** Request `CAMERA` permission *only* when the user enters Scan, explaining why; denial gracefully returns without blocking any other Quire feature. Do NOT add `CAMERA` permission to `AndroidManifest.xml` until this branch is approved for merge!
* **No OCR in First Scanner Cut:** Never add Play-services / cloud OCR. Any future offline OCR requires a separate model-size, license, accuracy, and ABI ADR.

### 3.2 Strictly Offline Read Aloud (TTS)
* Uses Android `android.speech.tts.TextToSpeech` **exclusively** with installed voices where `Voice.isNetworkConnectionRequired == false`.
* **Never** triggers voice/model downloads or prompts network access. If no offline voice is installed on the device, clearly explains *"No offline voice installed on this device"* while keeping normal reading 100% unaffected.
* Extracts page text locally via `:core:pdf-engine`; cleanly informs the user on scanned/image-only PDFs that no selectable text is present.
* Compact bottom mini-bar: Play/Pause, Prev/Next Page, Speed (`0.75x`–`2.0x`), Stop, auto-scrolling to the spoken page.

---

## 4. Handoff Gate
Deliver `docs/spikes/OPTIONAL_FEATURES_FEASIBILITY.md` containing: dependency additions, APK size delta (`arm64-v8a`), native `.so` & 16 KB check, permission changes, zero-network verification, and test matrix results before any merge to main.
