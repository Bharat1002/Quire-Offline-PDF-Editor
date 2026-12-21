# Privacy Policy — Quire: Offline PDF Editor

**Effective Date:** 21 December 2026  
**Application:** Quire: Offline PDF Editor (`com.quire.pdf`)  
**Developer:** Bharat1002

## 1. Zero Data Collection & Zero Network Access
**Quire: Offline PDF Editor** is designed from the ground up to operate **100% offline on your device**.

* **No Internet Permission:** Quire does **not** request Android's `INTERNET`, `ACCESS_NETWORK_STATE`, or `ACCESS_WIFI_STATE` permissions. You can independently verify this at any time in Android *Settings → Apps → Quire → Permissions* (or inside Quire's *Settings → Privacy Proof*).
* **No Personal Data Collected or Shared:** Quire does not collect, transmit, sell, or share any personal information, documents, usage analytics, crash telemetry, advertising IDs, or diagnostics with the developer or any third party.
* **No Accounts, No Ads, No Trackers:** Quire contains zero advertising SDKs, zero analytics libraries, and requires no account or sign-in.

## 2. How Your Documents & Local Data Are Handled
* **Local Storage Access Framework (SAF):** Quire only reads PDFs and images that you explicitly select using Android's system file picker, Photo Picker, or Share menu. Quire never scans or crawls your device storage.
* **Non-Destructive Saving:** When you annotate, sign, organize, merge, split, compress, protect, or watermark a PDF, Quire processes the document strictly in local on-device storage and exports a **new copy** to a location you choose.
* **Local App Metadata:** Quire stores only lightweight local metadata on your device (recent file references, last-read page number, bookmarks, saved visual signature images, and display preferences). Cloud app backup (`android:allowBackup`) is disabled so your local signatures and recent history are not uploaded automatically.
* **Passwords:** PDF passwords entered to open, lock, or unlock a document are held only transiently in memory during the active operation and are never saved to disk or logged.
* **Optional Biometric Lock:** If you enable App Lock, authentication is handled locally by Android's system biometric / device-credential prompt (`USE_BIOMETRIC`). Quire never accesses or stores biometric data.
* **Optional Camera for Document Scanning:** If you open *Scan Document*, Quire requests Android's `CAMERA` permission strictly to capture paper pages locally on your device. Camera access is optional—denying it leaves all other PDF features unaffected and still lets you import existing photos via Android's Photo Picker. Captured scratch images are stored only in private temporary cache and deleted automatically after saving or discarding.

## 3. External Android Services Outside Quire's Control
* **Third-Party Document Providers:** Android's system file picker may display cloud storage apps that you have installed on your device (such as Google Drive, Dropbox, or Nextcloud). Those providers are separate applications governed by their own privacy policies and connectivity; Quire processes only the content stream Android hands to it locally.
* **Explicit User Sharing:** Documents leave Quire only if you explicitly choose *Share* and hand a file to another app via the Android Sharesheet.

## 4. Children's Privacy
Because Quire collects zero data from any user, it does not knowingly collect personal information from children or anyone else.

## 5. Contact
If you have questions about this Privacy Policy or wish to inspect the source code, please open an issue on the project repository:
`https://github.com/Bharat1002/Quire-Offline-PDF-Editor`
