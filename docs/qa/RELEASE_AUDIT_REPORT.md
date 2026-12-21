# Quire: Offline PDF Editor — Release Audit Report

> **Audit Date:** 21 December 2026  
> **Candidate:** `com.quire.pdf` `1.0.0` (`versionCode = 1`)  
> **SDK Baseline:** `minSdk = 35`, `compileSdk = 36`, `targetSdk = 36` (Play Aug 2026 compliant)  
> **Companion Reports:** [OFFLINE_PRIVACY_AUDIT.md](OFFLINE_PRIVACY_AUDIT.md) · [TEST_MATRIX.md](TEST_MATRIX.md) · [PERFORMANCE_BASELINE.md](PERFORMANCE_BASELINE.md)

---

## 1. Executive Summary

All **local build, static security, R8 Full Mode shrinking, 16 KB ELF alignment, lint, and unit-test gates** are **GREEN** with **0 warnings** and **241 / 241 tests passing**. The full 11-screen application (including PDF Reader, Annotations, Visual Signature Pad, Images-to-PDF, Notes/Text-to-PDF, Page Organizer, Merge, Split, Compression, AES-256 Security, Metadata Removal, Watermark, and Biometric App Lock) compiles to a **`6.83 MB` minified Release APK** (`8.14 MB` AAB) with **zero network permissions** and **100% 16 KB ELF64 alignment**.

---

## 2. Gate-by-Gate Verification Table

| Gate | Command / Evidence | Status |
| :--- | :--- | :---: |
| **Compiler Hygiene** | All 10 Gradle modules (Debug + Release) | **PASS (0 warnings)** |
| **Unit & Robolectric Tests** | 37 suites across 8 modules (`241 / 241` tests) | **PASS** |
| **Release Vital Lint** | `:app:lintVitalRelease` | **PASS** |
| **R8 Full Mode Release Build** | `:app:assembleRelease` (`6.83 MB`) & `:app:bundleRelease` (`8.14 MB`) | **PASS** |
| **Zero-Network Manifest** | `:app:verifyNoInternetPermission` + `aapt2 dump permissions` | **PASS (0 network/ad/storage perms)** |
| **Forbidden SDK Classpath** | `:app:verifyForbiddenSdkDependencies` (165 debug / 159 release) | **PASS (0 violations)** |
| **Remote Code Source Scan** | `:app:verifyNoRemoteLoadingCode` | **PASS (0 findings)** |
| **16 KB Page Size (ZIP + ELF64)** | `:app:verify16KbSupport` (`4/4` AndroidX `.so` `STORED` + `PT_LOAD p_align=16384`) | **PASS** |
| **AOT Baseline Profiles** | `:baselineprofile:assembleBenchmarkRelease` + `assets/dexopt/baseline.prof` (`5,374 B`) | **PASS (Refresh on device before Play upload)** |
| **Release Signing Support** | `keystore.properties` / `QUIRE_KEYSTORE_*` env vars wired in `:app/build.gradle.kts` (`keystore.properties.example`) | **READY (Generate upload `.jks` locally before Play upload)** |
| **GitHub Actions CI** | `.github/workflows/ci.yml` (241 unit tests + R8 Release + all 4 privacy/16 KB gates) | **PASS (Configured)** |
| **Play Store Metadata & Privacy Policy** | `docs/PRIVACY_POLICY.md` + `docs/PLAY_STORE_LISTING.md` (Data Safety: No data collected/shared) | **READY (Enable GitHub Pages URL before Play upload)** |
| **Physical API 35/36 & 16 KB Emulator E2E** | See `TEST_MATRIX.md` Section 2 | **REQUIRED BEFORE PLAY UPLOAD** |

---

## 3. Known Limitations & Honest Product Scope (Verified Against ADR-011)
* Non-destructive editing in v1.0 always exports via **Save a Copy** (never overwrites arbitrary SAF source URIs in place).
* Drawn signatures are **visual signature stamps**, not cryptographic X.509 digital certificates.
* Existing paragraph text rewriting, secure redaction, OCR, and full XFA form editing are intentionally excluded from v1.0.
* PDFBox-Android (`2.0.27.0`, Apache 2.0, last published Jan 2023) remains strictly isolated behind `PdfMutationEngine` so it can be upgraded or swapped without touching UI or storage layers.

---

## 4. Exact Sign-Off Commands Re-Verified

```powershell
.\gradlew.bat :core:model:test :core:common:testDebugUnitTest :core:database:testDebugUnitTest :core:pdf-engine:testDebugUnitTest :core:ui:testDebugUnitTest :feature:home:testDebugUnitTest :feature:viewer:testDebugUnitTest :feature:tools:testDebugUnitTest :app:assembleRelease :app:bundleRelease :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies :app:verifyNoRemoteLoadingCode :app:verify16KbSupport --no-configuration-cache --max-workers=4
```
