# Agent 06 · Core UI, Design System & Shared Components (`:core:ui`)

> **Wave:** Wave 1 (Parallel with Agents 02, 03, 04, 05)  
> **Module:** `:core:ui`  
> **Role:** Android Compose Design System Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md` (Section 4.3) and `QUIRE_MASTER_PLAN.md` (Section 4).

---

## 1. Mission
Build Quire's lean, serene, accessible Material 3 Compose Design System inside `:core:ui`. Keep dependencies minimal—no Lottie, no icon-pack bloat, no Coil/network image loaders, no ViewModels or storage dependencies.

---

## 2. Exclusive Write Scope
* `:core:ui/src/**` (main, test, previews)
* **Do NOT edit** `:core:model`, `:core:common`, `:core:database`, `:core:pdf-engine`, `:app`, or `:feature:*`.

---

## 3. Design Tokens & Shared Components

### 3.1 `QuireTheme`
* **Dynamic Color First:** Defaults to Android 15 `dynamicLightColorScheme` / `dynamicDarkColorScheme`.
* **Fallback Brand Palette ("Warm Parchment & Ink Slate"):**
  * Light: `background = #FAF8F5`, `surfaceContainer = #F2EFE9`, `primary = #1B2432`, `secondary = #4A5568`, `tertiary = #C84B31`.
  * Dark: `background = #111318`, `surfaceContainer = #1A1D24`, `primary = #E6E1DA`, `secondary = #A8B1BF`, `tertiary = #E87A64`.
* **Typography:** System variable sans-serif + `QuireMonoTextStyle` (`FontFamily.Monospace`, `fontFeatureSettings = "tnum"`) for page indicators (`12 / 48`), byte sizes (`3.4 MB`), and page-range inputs.

### 3.2 Page-Only GPU Reading Mode Modifier (`ReadingModeModifier.kt`)
* `Modifier.applyPageReadingMode(mode: ReadingMode)` using Android `RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(...))` inside Compose `graphicsLayer`.
* **Critical Rule:** Intended strictly for the **PDF page content node**, NEVER the parent `Scaffold` or toolbars!
  * `STANDARD`: no-op.
  * `DARK_SMART_INVERT`: luminance-inverting matrix yielding low-glare dark charcoal (`#16161A`) paper & warm light text.
  * `SEPIA`: warm parchment tint (`R=1.00, G=0.93, B=0.80`).

### 3.3 Reusable Stateless Components (Immutable & Strong-Skipping Friendly)
1. **`QuireScaffold`**: Material 3 scaffold consuming caller-passed `WindowInsets` (`WindowInsets.safeDrawing` default) without inventing conflicting global edge-to-edge behavior.
2. **`OperationProgressDialog` / `OperationProgressPanel`**: Displays stage label (`PdfOperationStage` mapped cleanly), determinate `LinearProgressIndicator` when `progress.fraction != null` OR honest indeterminate indicator when `null`, item label, and explicit **Cancel** button.
3. **`PdfPasswordDialog`**: Password visibility toggle, inline invalid-password feedback, `ImeAction.Done` submit, Cancel; clears local text state on dismiss/submit.
4. **`QuireEmptyState` & `RecoverableErrorPanel`**: Minimalist vector icon, headline, clear guidance, primary/retry action button.
5. **`QuireFileRow`**: Reusable file list item with safe ellipsized filename, tabular metadata row, access-status pill (e.g., *Unavailable* / *Temporary*), favorite button (`>= 48dp`), and overflow menu slot.
6. **`PageThumbnailCard`**: Paper-ratio card (`1 : 1.414`), 1-based tabular page pill, selection overlay, rotation badge, and subtle placeholder.
7. **`ConfirmDiscardOrSaveSheet`**: Clean modal sheet for unsaved edits (**Save a Copy** / **Discard** / **Keep Editing**).
8. **`PdfErrorMapper` & `FormatUtils`**: Maps every `PdfError` variant to clean, honest, privacy-safe copy (no raw stack traces or URIs) + deterministic byte/relative-time formatting.
9. **`ImmersiveSystemBarsEffect(immersive: Boolean)`**: Smoothly hides/restores system bars for distraction-free reading, always restoring bars on dispose.

### 3.4 Accessibility & Adaptive Standards
* Minimum `48dp` interactive touch targets; TalkBack content & state descriptions without duplicate spoken labels.
* Never use fixed-height containers that clip text at `200%` font scale.
* Respect reduced-motion settings; width-aware layout slots for narrow phones, landscape, foldables, and tablets.

---

## 4. Required Tests & Previews (`:core:ui/src/test/`)
* `PdfErrorMapperTest` (100% coverage of every `PdfError` sealed variant).
* `FormatUtilsTest` (bytes + relative times).
* `ReadingModeMatrixTest` (validates white/black mapping for `DARK_SMART_INVERT` and blue reduction for `SEPIA`).
* Compose UI/semantics tests for `OperationProgressDialog`, `PdfPasswordDialog`, and unlabeled-button / `48dp` target assertions.
* `@Preview` gallery (Light, Dark, `fontScale = 1.5f`, Tablet width).

---

## 5. Verification Command
```powershell
.\gradlew.bat :core:ui:compileDebugKotlin :core:ui:testDebugUnitTest
```
