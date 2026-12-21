# Wave 6 Optional Features Feasibility & Impact Report

> **Verified Date:** 21 December 2026  
> **Reference:** [docs/subagents/14-optional-scanner-and-offline-readaloud.md](../subagents/14-optional-scanner-and-offline-readaloud.md)

| Feature | Dependencies Added | License | Release APK Delta | Native `.so` Added | 16 KB ELF64 Status | Permissions Added | Decision |
| :--- | :--- | :--- | :---: | :--- | :---: | :--- | :---: |
| **Part 6.1: Offline Read Aloud (TTS)** | None (Android `TextToSpeech` + existing lazy PDFBox `PDFTextStripper`) | Platform / Apache 2.0 | **`+49 KB`** (`6.83 MB → 6.87 MB`) | `0` | **100% PASS** (`4/4` `.so` 16 KB) | `None` | **APPROVED & MERGED** |
| **Part 6.2: Offline Document Scanner** | `androidx.camera:camera-{core,camera2,lifecycle,view}:1.4.2` (zero OpenCV, zero ML Kit) | Apache 2.0 | **`+0.64 MB`** (`6.87 MB → 7.51 MB`; AAB `8.97 MB`) | `libimage_processing_util_jni.so` (`29 KB`), `libsurface_util_jni.so` (`4.8 KB`) | **100% PASS** (`8/8` `.so` `STORED` + `PT_LOAD p_align=16384`) | `CAMERA` (`android.hardware.camera` `required="false"`, requested strictly at runtime on Scan entry with Photo Picker fallback) | **APPROVED & MERGED** |

## Verification Gates Confirmed
* `:app:verifyNoInternetPermission` (Debug + Release): **PASS (0 forbidden permissions)**
* `:app:verifyForbiddenSdkDependencies` (174 debug / 168 release components): **PASS (0 violations)**
* `:app:verifyNoRemoteLoadingCode`: **PASS (0 remote loading patterns)**
* `:app:verify16KbSupport`: **PASS (8/8 native `.so` entries verified `STORED` + `ELF64 PT_LOAD p_align = 16384`)**
* All unit tests across `:core:pdf-engine`, `:feature:viewer`, `:feature:home`, and `:feature:tools` — **PASS**
