# Agent 07 · Home, Recents, Settings & App Lock (`:feature:home`)

> **Wave:** Wave 2 (Parallel MVP with Agents 08, 09, 10)  
> **Module:** `:feature:home`  
> **Role:** Android Product UI Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md`, `QUIRE_MASTER_PLAN.md`, and confirm Wave 1 gates passed.

---

## 1. Mission
Deliver Quire's fast, serene, privacy-verifiable landing experience inside `:feature:home`: prominent **Open PDF**, Recents & Favorites (strictly user-opened URIs — never crawling device storage!), Settings with a live **Privacy Proof Card**, pending-output crash-recovery banner, and (v1.2) optional Biometric/Device-Credential App Lock.

---

## 2. Exclusive Write Scope
* `:feature:home/src/**`
* **Do NOT edit** `:app`, `:core:*`, `:feature:viewer`, or `:feature:tools`.
* Export `HomeRouteEntry`, `SettingsRouteEntry`, and `QuireAppLockGate` with typed callbacks for `:app`'s `QuireNavHost`.

---

## 3. Screens & Flows

### 3.1 Home Screen (`HomeScreen` + `HomeViewModel`)
* **Primary Action:** Prominent **Open PDF** FAB launching SAF `ActivityResultContracts.OpenDocument()` filtered to `arrayOf("application/pdf")`.
* **Pending Export Recovery Banner:** Queries `StagingAndPendingStore.listPendingOutputs()` on startup/resume; if any valid durable pending output exists after an earlier crash or failed SAF export, displays a clean banner: *"Unsaved PDF ready — Save a Copy / Discard"*.
* **Quick Tools Row/Grid:** Compact launcher tiles wired via callbacks (MVP: *Images to PDF*, *Notes to PDF*; v1.1+: *Organize*, *Merge*, *Split*; v1.2+: *Compress*, *Lock / Metadata*, *Watermark*).
* **Recents & Favorites:**
  * Filter chips: `All` | `Favorites` + collapsible local filename search bar.
  * `LazyColumn` with stable `key = { it.uriString }` — **Home cold start must NEVER parse or open every recent PDF!**
  * Cover thumbnails loaded lazily from local WebP cache files via `BitmapFactory` on `dispatchers.io` + bounded `LruCache` (zero network).
  * Shows filename, 1-based reading progress (`Page 12 / 48`), byte size, last opened time, and access badge (*Temporary* / *Unavailable*).
  * **Revoked / Missing URI Recovery:** Never silently removes the recent entry. Tapping an unavailable entry opens a clean dialog: **"Choose File Again"** (SAF picker) or **"Remove from Recents"**.
  * **Remove from Recents:** Includes Undo snackbar and explicitly never deletes the external PDF.
* **Incoming External Intent Handler Callback:** Exports `handleExternalDocumentUri(uri, intentFlags)` for `MainActivity` (`ACTION_VIEW`, `ACTION_SEND`) — respects temporary/read-only grants honestly without claiming permanent Recents availability when persistable flags are absent.

### 3.2 Settings & Privacy Proof Screen (`SettingsScreen` + `SettingsViewModel`)
* **Appearance:** Theme (`System` / `Light` / `Dark`), Material You Dynamic Color toggle.
* **Reading Defaults:** Default Reading Mode (`Standard` / `Smart Dark` / `Sepia`), Keep Screen On While Reading toggle.
* **Privacy & Security:**
  * **Live Privacy Proof Card:** Inspects `PackageManager.getPackageInfo(packageName, GET_PERMISSIONS).requestedPermissions` at runtime to verify **`0 network permissions requested`**, offers a direct button to Android *App Info* (`ACTION_APPLICATION_DETAILS_SETTINGS`), AND clearly notes that external SAF cloud providers installed on the phone are outside Quire's network boundary.
  * **Hide from Recents Switcher (`FLAG_SECURE`):** User-controlled toggle (off by default, with clear explanation that it also blocks screenshots).
  * **App Lock Toggle (v1.2):** Checks `BiometricManager.canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)` before enabling.
* **Storage Hygiene:** Shows live `calculateDisposableCacheBytes()` + **"Clear Disposable Cache"** button (never deletes durable pending exports or saved signatures!).
* **About:** App version + offline Open-Source Licenses & `THIRD_PARTY_NOTICES` screen.

### 3.3 `QuireAppLockGate` (v1.2 Ready)
* Lightweight composable wrapper triggering `BiometricPrompt` (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`) when `appLockEnabled == true`, with clean locked fallback screen + **"Unlock Quire"** CTA.

---

## 4. Required Unit Tests (`:feature:home/src/test/`)
* `HomeViewModelTest`: search & favorites filtering (Turbine), SAF pick persists recent and navigates, user-cancelled picker is a clean no-op, temporary share URI records `DocumentAccessState.TEMPORARY`, revoked URI shows recovery dialog, Remove from Recents leaves external file untouched, pending-output banner lists and discards/exports cleanly.
* `SettingsViewModelTest`: all preference toggles persist, Clear Cache updates displayed bytes to `0 B` and emits snackbar.

---

## 5. Verification Command
```powershell
.\gradlew.bat :feature:home:testDebugUnitTest
```
