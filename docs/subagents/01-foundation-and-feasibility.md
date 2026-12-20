# Agent 01 · Foundation, Feasibility Spikes & Frozen Contracts

> **Wave:** Wave 0 (Sequential — unblocks all parallel subagents)  
> **Role:** Android Platform & Build Architect  
> **Prerequisites:** Read `ARCHITECTURE.md`, `QUIRE_MASTER_PLAN.md`, `DECISION_LOG.md`, and `docs/PLATFORM_AND_LIBRARY_REVIEW.md`.

---

## 1. Mission
Bootstrap the Android 15+ (`minSdk = 35`, `compileSdk = 36`, `targetSdk = 36`) multi-module Gradle repository, execute time-boxed feasibility spikes to eliminate library risk before broad coding, install Zero-Network & 16 KB build guardrails, and freeze all shared Kotlin contracts in `:core:model` and `:core:common`.

---

## 2. Exclusive Write Scope
* Root Gradle: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/**`, `.gitignore`
* `build-logic/**` (convention plugins + guardrail tasks)
* Initial `build.gradle.kts` & empty `AndroidManifest.xml` / package stubs for ALL modules (`:core:*`, `:feature:*`, `:baselineprofile`)
* `:core:model/**`
* `:core:testing/**` (initial test rules, fakes skeleton, synthetic `TestPdfFactory`)
* `:app/build.gradle.kts`, `:app/proguard-rules.pro`, `:app/src/main/AndroidManifest.xml`, `:app/src/main/res/**`, minimal `MainActivity` + `QuireAppContainer` skeleton
* `docs/BUILD_ENVIRONMENT.md`, `docs/spikes/FEASIBILITY_DECISIONS.md`, Coordinator-approved `DECISION_LOG.md` updates

---

## 3. Detailed Tasks

### A. Verified 2026 Build Toolchain
1. Configure `minSdk = 35`, `compileSdk = 36`, `targetSdk = 36` from one convention plugin (`build-logic`).
2. Select a **mutually compatible 2026 release set**: AGP **`8.9.0+`** (required for API 36!), Kotlin `2.1+` / `2.2+`, KSP (**never KAPT**), Compose BOM, Navigation, Lifecycle, Room, DataStore, Coroutines. Record exact JDK/AGP/Gradle/SDK versions in `docs/BUILD_ENVIRONMENT.md`.
3. Enable configuration cache, parallel builds, non-transitive R classes, Compose Strong Skipping, and R8 Full Mode (`android.enableR8.fullMode=true`).
4. **Lightweight Default (ADR-009, ADR-010):** Use manual constructor injection (`QuireAppContainer`); do **NOT** add Hilt, WorkManager, or Coil.
5. Configure `useLegacyPackaging = false` for uncompressed 16 KB ZIP-aligned `.so` packaging, `arm64-v8a` + `x86_64` ABI filtering, and record an **empty Compose release APK baseline size** before adding PDF/Ink libraries.

### B. Time-Boxed Feasibility Spikes (`docs/spikes/FEASIBILITY_DECISIONS.md`)
Record a structured table for every candidate: *pinned version, required API/extension, compile requirements, tested flows, APK size delta, `.so` list + 16 KB status, license, limitations, and Accept / Reject / Defer decision*.
1. **Native `PdfRenderer` V2 Spike:** Open plain + password-protected PDF (`LoadParams`), render pages with rotation/CropBox, test `searchText`, `selectContent`, `getFormWidgetInfos`, `applyEdit`, `write()`, one-open-page gate, and pipe-backed SAF spooling.
2. **AndroidX PDF & Ink Spike:** Evaluate `androidx.pdf:pdf-compose` (`@ExperimentalPdfApi`), `PdfViewerFragment`, `EditablePdfViewerFragment` (`@RequiresExtension(S, 18)` runtime check!), and `androidx.ink` (`1.0.0` stable — inspect native `.so` size & 16 KB alignment). Confirm zero Play-services OCR artifact.
3. **`PDFBox-Android` (`2.0.27.0`) Spike:** Verify lazy `PDFBoxResourceLoader.init()`, exact `MemoryUsageSetting.setupTempFileOnly()` temp-dir overload, Images-to-PDF (compare size/speed vs native `PdfDocument`!), merge, split, rotate, PNG stamp, AES-256 protect/unlock, malformed-PDF resilience, minimal R8 rules, and APK delta.
4. **SAF Spike:** Verify `OpenDocument`, `CreateDocument`, `OpenDocumentTree`, temporary `ACTION_SEND` grants, pipe-backed URIs, revoked access, and mid-stream write failures.

### C. Freeze Shared Contracts & `:core:testing`
* Implement every frozen pure-Kotlin contract in `:core:model` (Section 3.1 of `ARCHITECTURE.md`) with JVM unit tests (`PdfOperationProgress.fraction`, `NormalizedRect.clamped()`, `RotationDegrees`, `PdfPassword.clear()` / `toString()` redaction).
* Place the `:core:common` and `:core:pdf-engine` interface definitions cleanly so Wave 1 agents compile against frozen interfaces with zero drift.
* Create `:core:testing` (`MainDispatcherRule`, `TestQuireDispatchers`, fake repositories/engines, and synthetic `TestPdfFactory` generating multi-page vector/image/rotated test PDFs offline).

### D. Automated Guardrails & Manifest
* `:app/src/main/AndroidManifest.xml`: `android:allowBackup="false"`, `android:enableOnBackInvokedCallback="true"`, network/ad permission `tools:node="remove"` safety net, `MainActivity` intent filters (`ACTION_VIEW` PDF, `ACTION_SEND` PDF/image, `ACTION_SEND_MULTIPLE` images).
* Custom Gradle tasks: `verifyNoInternetPermission` (Debug + Release merged manifests), `verifyForbiddenSdkDependencies` (prints full dependency tree on failure), `verifyNoRemoteLoadingCode`, and `verify16KbSupport`.

---

## 4. Acceptance Criteria & Verification
```powershell
.\gradlew.bat :core:model:test :app:assembleDebug :app:assembleRelease :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies
```
`docs/spikes/FEASIBILITY_DECISIONS.md` and `docs/BUILD_ENVIRONMENT.md` must be complete and approved before Wave 1 begins.
