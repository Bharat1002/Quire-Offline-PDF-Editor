# Quire: Offline PDF Editor — Size & Performance Baseline

> **Recorded:** 21 December 2026  
> **Build Variant:** `release` (R8 Full Mode, `isMinifyEnabled = true`, `isShrinkResources = true`, `minSdk = 35`, `compileSdk/targetSdk = 36`, ABIs: `arm64-v8a` + `x86_64`)

---

## 1. Measured Binary & Package Sizes (Verified Locally)

| Artifact | Wave 0 Baseline (Empty Shell) | Pre-Trim Full App (All 11 Screens) | **Post-Trim Full App (BouncyCastle PQC Excluded)** | Provisional Stretch Goal |
| :--- | :---: | :---: | :---: | :---: |
| **`app-release.apk`** (`arm64-v8a` + `x86_64`) | `7.76 MB` | `10.79 MB` | **`6.83 MB`** (`7,159,410 B`) | `< 15 MB` ✅ |
| **`app-release.aab`** (Play Store Bundle) | — | `12.10 MB` | **`8.14 MB`** (`8,531,028 B`) | `< 18 MB` ✅ |

### Key Optimization Finding (Part 5.1)
Inspecting `app-release.apk` revealed **`4.04 MB` compressed (`7.97 MB` raw)** of unused BouncyCastle Post-Quantum Cryptography property files (`org/bouncycastle/pqc/crypto/picnic/lowmc.properties` and `org/bouncycastle/pqc/crypto/sike/p*.properties`) bundled transitively via PDFBox-Android's BouncyCastle dependency. Excluding `/org/bouncycastle/pqc/**`, `/org/bouncycastle/x509/CertPathReviewerMessages*.properties`, `/DebugProbesKt.bin`, and `/kotlin-tooling-metadata.json` in `QuireAndroidApplicationConventionPlugin` reduced the minified Release APK by **`3.96 MB` (-36.7%)** with zero functional impact on PDF AES-256 encryption/decryption.

### Internal Composition of `app-release.apk` (`6.83 MB`)
| Bucket | Count | Compressed Size | Notes |
| :--- | :---: | :---: | :--- |
| `classes.dex` | **1 single DEX** | `~4.55 MB` | Compose, Material 3, Room, DataStore, R8-shrunk PDFBox + BouncyCastle |
| `assets/` | 114 | `~1.55 MB` | PDFBox standard font metrics & glyph tables (lazy-initialized off-main) |
| `resources.arsc` + `res/` | 387 | `~0.55 MB` | Shrunk Material 3 & vector icons |
| `lib/` (`.so`) | 4 | **`33.4 KB`** | Only official AndroidX `libandroidx.graphics.path.so` & `libdatastore_shared_counter.so` |

---

## 2. 16 KB Memory Page Size Alignment Verification (Verified Locally)

Verified mathematically by `:app:verify16KbSupport` parsing both ZIP storage method and ELF64 Program Header `PT_LOAD` `p_align`:

| Native Library inside `app-release.apk` | Size | ZIP Method | Min ELF64 `PT_LOAD p_align` | 16 KB Status |
| :--- | :---: | :---: | :---: | :---: |
| `lib/arm64-v8a/libandroidx.graphics.path.so` | `10,096 B` | `STORED` | `16384` (`2**14`) | **PASS** |
| `lib/arm64-v8a/libdatastore_shared_counter.so` | `7,112 B` | `STORED` | `16384` (`2**14`) | **PASS** |
| `lib/x86_64/libandroidx.graphics.path.so` | `10,760 B` | `STORED` | `16384` (`2**14`) | **PASS** |
| `lib/x86_64/libdatastore_shared_counter.so` | `6,224 B` | `STORED` | `16384` (`2**14`) | **PASS** |

*Zero third-party native `.so` binaries (zero PdfiumAndroid, zero OpenCV, zero native Ink C++ loaders).*

---

## 3. Runtime Performance Benchmarks (Pending `:baselineprofile` Module & Named Hardware)

Per ADR-012, runtime thresholds will be recorded and frozen after running `:baselineprofile` Macrobenchmarks (Part 5.2) on named Android 15 (API 35) and Android 16 (API 36) devices:

| Metric | Provisional Stretch Goal | API 35 Device Result | API 36 Device Result |
| :--- | :---: | :---: | :---: |
| Cold Start TTID | `< 450 ms` | _Pending Part 5.2 + device_ | _Pending Part 5.2 + device_ |
| Open-to-First-Rendered-Page | `< 350 ms` (typical doc) | _Pending Part 5.2 + device_ | _Pending Part 5.2 + device_ |
| Scroll P95 Frame Time (60/120 Hz) | `<= 8.3 ms` (120 Hz) | _Pending Part 5.2 + device_ | _Pending Part 5.2 + device_ |
| Home Idle PSS | `< 65 MB` | _Pending device_ | _Pending device_ |
| 100 MB / 500-Page Stress Peak PSS | `< 180 MB` | _Pending device_ | _Pending device_ |
