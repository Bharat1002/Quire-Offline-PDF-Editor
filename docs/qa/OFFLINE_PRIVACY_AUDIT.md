# Quire: Offline PDF Editor — Offline & Privacy Audit

> **Audit Date:** 21 December 2026  
> **App Version:** `1.0.0` (`versionCode = 1`, `com.quire.pdf`)  
> **Build Audited:** Minified R8 Full Mode `app-release.apk` (`7.51 MB`) & `app-release.aab` (`8.97 MB`)  
> **Verdict:** **PASS (Static & Build-Time Gates)** · *Runtime Airplane Mode walkthrough pending physical Android 15/16 device*

---

## 1. Verbatim `aapt2 dump permissions` (Release APK)

Command executed:
```powershell
aapt2.exe dump permissions app\build\outputs\apk\release\app-release.apk
```

Exact output:
```text
package: com.quire.pdf
uses-permission: name='android.permission.CAMERA'
uses-permission: name='android.permission.USE_BIOMETRIC'
uses-permission: name='android.permission.USE_FINGERPRINT'
permission: com.quire.pdf.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
uses-permission: name='com.quire.pdf.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
```

### Permission Verification Table
| Permission Category | Status | Evidence |
| :--- | :--- | :--- |
| `INTERNET` / `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` | **ABSENT (0)** | Confirmed by `aapt2 dump permissions` AND `:app:verifyNoInternetPermission` (Debug + Release). |
| Advertising / Telemetry (`AD_ID`, `ACCESS_ADSERVICES_*`) | **ABSENT (0)** | Confirmed by `aapt2` and manifest merger. |
| Broad Storage (`MANAGE_EXTERNAL_STORAGE`, `READ_EXTERNAL_STORAGE`) | **ABSENT (0)** | SAF & Android Photo Picker only. |
| Camera (`android.permission.CAMERA`) | **Present (Optional Local Scan)** | `android.hardware.camera` marked `required="false"`; requested strictly at runtime when entering Scan Document, with Photo Picker fallback if denied. |
| Microphone / Location | **ABSENT (0)** | Never requested. |
| `USE_BIOMETRIC` / `USE_FINGERPRINT` | **Present (Optional Local Gate)** | Used strictly for optional on-device `QuireAppLockGate` (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`). |

---

## 2. Dependency & Source Code Audits

| Gradle Task | Scope | Result |
| :--- | :--- | :--- |
| `:app:verifyNoInternetPermission` | Debug + Release merged `AndroidManifest.xml` | **PASS** — `0` forbidden permissions |
| `:app:verifyForbiddenSdkDependencies` | `debugRuntimeClasspath` (`165` components) & `releaseRuntimeClasspath` (`159` components) | **PASS** — `0` banned HTTP/analytics/ad/cloud/Play-Services SDKs |
| `:app:verifyNoRemoteLoadingCode` | All `src/main` Kotlin/Java across all 10 modules | **PASS** — `0` `HttpURLConnection`, `Socket`, `OkHttpClient`, or remote `WebView.loadUrl` patterns |

---

## 3. Local Data & Privacy Controls Verified in Code

* **Cloud Backup Disabled:** `android:allowBackup="false"` in `app/src/main/AndroidManifest.xml`.
* **3-Class Local Storage (`DefaultStagingAndPendingStore`):**
  * Disposable scratch/spools/thumbnails stay strictly in `cacheDir/`.
  * Durable pending exports stay in `noBackupFilesDir/pending/` (not cache-evictable, not cloud-backed, exposed only as opaque UUIDs).
  * Saved signatures stay in `filesDir/signatures/` with path-traversal guards and no Room BLOBs.
* **Zero Secret Persistence / Logging:** `PdfPassword` wraps `CharArray`, redacts `toString()` to `"PdfPassword(***)"`, clears memory in `finally`, and is never stored in Room or DataStore.
* **Honest UI Disclosures:**
  * Settings Live Privacy Proof Card inspects runtime `PackageManager.GET_PERMISSIONS`, links directly to Android *App Info*, and transparently explains that third-party SAF cloud providers are external apps outside Quire's network boundary.
  * Drawn signatures are explicitly labeled **visual signature stamps**, not cryptographic digital certificates.
  * Metadata removal honestly states Info & XMP scope (without over-claiming erasure of comments, attachments, or prior incremental revisions).
  * PDF encryption permission flags are explicitly labeled advisory (not DRM).

---

## 4. Pending On-Device Runtime Verification
- [ ] Full Airplane Mode end-to-end walkthrough on a physical Android 15 / Android 16 device.
- [ ] `adb logcat` inspection during password-protected open, signature draw, and Save a Copy confirming zero leaked URIs, passwords, PDF text, or signature bytes.
