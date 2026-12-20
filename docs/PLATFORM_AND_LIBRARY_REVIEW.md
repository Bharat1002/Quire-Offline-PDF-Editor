# Platform & Library Review — Verified 20 December 2026

This reference separates **verified Android platform & library facts** from **Quire engineering decisions**. Always re-check Maven releases during Wave 0 before freezing `gradle/libs.versions.toml` and before release.

---

## 1. Android SDK & Play Store Policy
* **Target SDK Mandate:** Starting **31 August 2026**, Google Play requires all new apps and app updates to target **Android 16 (API 36)** or higher. `targetSdk = 36` and `compileSdk = 36` are therefore mandatory baselines.
* **AGP Requirement for API 36:** Android 16 SDK setup requires **AGP 8.9.0 or higher** (Android Studio Meerkat 2024.3.1+ or newer). Do NOT use AGP 8.8.x with `compileSdk = 36`.
* **`minSdk = 35`:** Deliberate product decision for Android 15+ smoothness, native `PdfRenderer` V2 APIs, and zero legacy compat overhead.

---

## 2. Native Android 15 `PdfRenderer` (`android.graphics.pdf.PdfRenderer`)
* **API 35 Capabilities:**
  * Password-aware loading via `PdfRenderer(ParcelFileDescriptor, LoadParams)`.
  * `PdfRenderer.Page`: `searchText(query)`, `selectContent(...)`, `getFormWidgetInfos()`, `applyEdit(FormEditRecord)`.
  * Document metadata & saving: `getDocumentLinearizedType()`, `getPdfFormType()`, `write(ParcelFileDescriptor, removePasswordProtection)`.
* **Verified Concurrency Behavior:** Official Android 15+ documentation states `PdfRenderer` is **thread-safe** with internal locking, *but* only **one `PdfRenderer.Page` may be open at any given time**. Quire enforces a per-session `Mutex` / page gate so page lifetimes never overlap and every `Page` closes promptly in `finally`.
* **Seekable Descriptor Constraint:** `PdfRenderer` requires a seekable `ParcelFileDescriptor`. SAF providers returning pipes must be spooled cleanly to `cacheDir/import-spool/` via `PdfSourceResolver` (never `readBytes()`).

---

## 3. Jetpack `androidx.pdf` & `androidx.ink`
* **`androidx.pdf` (`1.0.0-beta01`, Aug 2026):**
  * `androidx.pdf:pdf-compose` (`PdfViewer` composable) is `@ExperimentalPdfApi`; later development builds have stricter AGP/compileSdk requirements — verify exact artifact metadata before pinning.
  * `androidx.pdf:pdf-ink` (`EditablePdfViewerFragment`) is `@ExperimentalPdfApi` AND carries `@RequiresExtension(extension = Build.VERSION_CODES.S, version = 18)`. **API 35 alone does NOT guarantee extension 18 on every device!** Always guard with `SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 18` and provide a clean fallback.
  * **Strictly Forbidden Artifact:** Never include `androidx.pdf:pdf-ocr-play-services` (violates zero-network / Play-services exclusion).
* **`androidx.ink` (`1.0.0` stable; `1.1.0-alpha14` dev):**
  * Prefer stable `1.0.0` if adopted.
  * **Native Library Note:** `androidx.ink` includes `ink-nativeloader` (`.so` native code). It is NOT pure Kotlin; audit its ABI footprint, APK size delta, and 16 KB ELF alignment during Wave 0. Never quote arbitrary latency figures (e.g., "4 ms") as universal promises—measure on real hardware.

---

## 4. `PDFBox-Android` (`com.tom-roush:pdfbox-android`)
* **Latest Maven Central Release:** `2.0.27.0` (Apache 2.0, pure Java — zero custom `.so` binaries), published **2 January 2023**.
* **Engineering Posture:** Because the fork's last stable release is nearly 4 years old, treat it as a **provisional, strictly isolated** mutation adapter inside `:core:pdf-engine/mutation/**`. Wave 0 must validate:
  1. Disk-backed `MemoryUsageSetting.setupTempFileOnly()` exact overload & temp-dir behavior.
  2. Lazy `PDFBoxResourceLoader.init(context)` startup cost.
  3. AES-256 compatibility against independent readers, malformed PDF resilience, and security posture.
  4. Minimal R8 Full Mode keep rules and actual APK size delta (avoiding broad `-keep ** { *; }` rules).

---

## 5. 16 KB Memory Page Size Compliance (Android 15+)
* Mandatory on Google Play for Android 15+ apps containing native `.so` libraries.
* AGP `8.5.1+` (including `8.9.0+`) automatically ZIP-aligns uncompressed `.so` files to 16 KB when `useLegacyPackaging = false`.
* **Audit Both Layers:** (1) ELF `LOAD` segment alignment (`2**14` via `llvm-objdump`) and (2) APK ZIP alignment, plus runtime boot verification on an Android 15 **16 KB page-size emulator**. If the final build bundles zero `.so` files, document that explicitly in `RELEASE_AUDIT_REPORT.md` and still run the 16 KB emulator smoke test.

---

## 6. Key Corrections Applied in v3.1 vs Earlier Drafts
| Topic | Previous Draft | Canonical v3.1 Decision |
| :--- | :--- | :--- |
| AGP Version | `8.8.2` | `8.9.0+` verified for `compileSdk = 36` in Wave 0. |
| DI & Background Cleanup | Hilt + WorkManager + Coil | Manual constructor DI (`QuireAppContainer`) + startup/`onTrimMemory` cleanup + `BitmapFactory`/`LruCache` (ultra-lightweight!). |
| `androidx.pdf` & `PDFBox` | Assumed drop-in | Time-boxed Wave 0 feasibility spikes (`docs/spikes/FEASIBILITY_DECISIONS.md`) before freezing contracts. |
| `PdfRenderer` Threading | Described as "not thread-safe" | Internally thread-safe, **one open page at a time** → per-session `Mutex` page gate. |
| Staging & Export | Pending outputs in `cacheDir` + "atomic SAF commit" | 3-class storage (`noBackupFilesDir/pending/` for durable pending outputs) + **Save a Copy** (never overwrite source in MVP). |
| R8 Keep Rules | Broad `-keep pdmodel.** { *; }` | Minimal empirically tested keep rules verified via Release Smoke Matrix. |
| Performance Budgets | Hard pass/fail numbers upfront | Provisional stretch goals until first vertical-slice benchmarks on real API 35/36 devices. |
