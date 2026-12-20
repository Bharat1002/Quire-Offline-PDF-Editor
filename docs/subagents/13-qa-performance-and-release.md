# Agent 13 · QA, Performance Baselines, Baseline Profiles & Release Audit

> **Wave:** Wave 5 (Runs after Coordinator's `:app` integration passes)  
> **Role:** Android Performance, Security & Release QA Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md`, `QUIRE_MASTER_PLAN.md`, `DECISION_LOG.md`, and `docs/PLATFORM_AND_LIBRARY_REVIEW.md`.

---

## 1. Mission
Independently verify the integrated **Quire: Offline PDF Editor** release candidate across functionality, R8 minified execution, Zero-Network privacy, 16 KB page-size alignment, accessibility, and Android 15/16 performance. Generate AOT Baseline Profiles and produce the complete release sign-off dossier. **Do not silently patch other agents' feature code**—log reproducible defects to the Coordinator so owning agents fix them cleanly.

---

## 2. Exclusive Write Scope
* `:baselineprofile/**`
* `:app/src/release/generated/baselineProfiles/**`
* `docs/qa/**` (`TEST_MATRIX.md`, `PERFORMANCE_BASELINE.md`, `OFFLINE_PRIVACY_AUDIT.md`, `RELEASE_AUDIT_REPORT.md`)
* Coordinator-assigned E2E instrumentation test suite / `:core:testing/**` fixture expansions
* Proposed minimal `:app/proguard-rules.pro` adjustments (submitted with R8 test proof)

---

## 3. Audit Pillars & Deliverables

### 3.1 Baseline Profiles & Real-Device Performance (`docs/qa/PERFORMANCE_BASELINE.md`)
* Implement `BaselineProfileGenerator` + `StartupAndScrollBenchmark` in `:baselineprofile`:
  * **Cold Start Journey:** Launch `MainActivity` → Home Recents & Quick Tools ready (`StartupProfile` enabled for DEX layout optimization).
  * **Viewer Journey:** Open test PDF → continuous scroll across 20 pages → zoom → toggle Reading Mode → exit.
  * **Tools Journey:** Navigate to Images-to-PDF and Page Organizer.
* Measure on at least one representative **API 35** and one **API 36** device/emulator (recording device model, RAM, Android build, ABI, and minified Release variant):
  * Cold TTID and Time-to-First-Rendered-Page (separately).
  * 60 Hz & 120 Hz scroll `FrameTimingMetric` (P50 / P95 / P99 / jank %).
  * PSS + Java heap + native heap (`dumpsys meminfo`) on Home, single page, zoomed page, 500-page text fixture, and 100 MB scan fixture.
  * `arm64-v8a` split APK size and universal AAB size via `bundletool` / `apkanalyzer` (breaking down top DEX packages, raw assets, and `.so` sizes).
* Compare measured baselines against provisional stretch goals (ADR-012) and recommend frozen regression budgets for future releases.

### 3.2 Zero-Network & Privacy Audit (`docs/qa/OFFLINE_PRIVACY_AUDIT.md`)
1. Run `verifyNoInternetPermission`, `verifyForbiddenSdkDependencies`, and `verifyNoRemoteLoadingCode` across Debug & Release.
2. Dump final Release APK permissions with `aapt2 dump permissions` and paste verbatim output confirming **0 network/ad/broad-storage permissions**.
3. Verify `allowBackup="false"`, zero sensitive logging (`adb logcat` inspection during password/open/sign flows confirming zero leaked URIs, passwords, PDF text, or signature bytes), and Airplane Mode end-to-end walkthrough.
4. Verify honest UI disclosures (SAF third-party providers, visual signature stamp wording, advisory permission flags, metadata scope).

### 3.3 16 KB Page Size & Minified R8 Release Audit (`docs/qa/TEST_MATRIX.md` & `RELEASE_AUDIT_REPORT.md`)
1. Run `verify16KbSupport`: inspect APK ZIP alignment + `llvm-objdump -p` `LOAD` (`2**14`) alignment on EVERY `.so` inside `lib/arm64-v8a/` (explicitly recording *"0 native libraries"* if none exist).
2. Install and run the **minified Release APK** on an Android 15 **16 KB page-size emulator** to verify zero `dlopen` crashes.
3. Run the full E2E stress matrix on the **minified Release APK** (not Debug only!):
   * Open plain, 500-page text, 100 MB scan, rotated/CropBox, AcroForm, XFA (read-only), encrypted (AES-256), zero-byte, truncated, and renamed `.txt` files.
   * Annotate, draw & stamp visual signature on a 90°-rotated page, **Save a Copy**, and verify the output opens cleanly in **Quire AND at least one independent PDF reader**.
   * Verify Images-to-PDF, Notes/Text-to-PDF (including Gujarati/Devanagari Unicode scripts), and (when included) Organizer, Merge, Split, Compress, Encrypt/Decrypt, Metadata Strip, Watermark.
   * Simulate process death (`adb shell am kill`), rotation, split-screen resize, revoked SAF URI, pipe-backed external share URI, mid-stream SAF write failure (verifying pending output remains retryable!), low storage, and mid-operation cancellation (verifying zero orphan `.part` files).
4. **Accessibility & Android 15 UX Audit:** TalkBack focus/labels, `48dp` touch targets, `200%` font scale, Edge-to-Edge across gesture & 3-button navigation + display cutouts, and Predictive Back gesture transitions.

---

## 4. Verification Commands
```powershell
.\gradlew.bat :app:assembleRelease :app:bundleRelease :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies :app:verifyNoRemoteLoadingCode :app:verify16KbSupport
```
