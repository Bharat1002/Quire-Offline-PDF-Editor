# Google Play Store Listing & Release Prep — Quire: Offline PDF Editor

## 1. Store Listing Copy (Honest, Zero Over-Claiming — ADR-011)

* **App Title (<= 30 chars):** `Quire: Offline PDF Editor` (25 chars)
* **Short Description (<= 80 chars):** `100% offline PDF reader & editor. No internet permission, no ads, Android 15+.` (78 chars)
* **Category:** Productivity
* **Tags:** PDF reader, PDF editor, Offline, Privacy, Document utilities

### Full Description Draft
> **Quire: Offline PDF Editor** is a fast, lightweight, strictly offline PDF reader and utility built natively for **Android 15 and higher**.
>
> **Verifiable Zero-Network Privacy**
> • Zero `INTERNET` permission—verify directly in Android App Info or Quire's built-in Privacy Proof card.
> • No ads, no accounts, no cloud nag screens, no analytics, and no telemetry.
> • Never crawls your device storage—opens only the files and images you explicitly choose via Android's system file picker and Photo Picker.
>
> **Smooth Reading & Non-Destructive Editing**
> • Crisp vertical scrolling, pinch & double-tap zoom, local text search with highlights, table of contents, bookmarks, and automatic resume from your last-read page.
> • Comfortable GPU-rendered Smart Dark and Warm Sepia reading modes.
> • Annotate with Pen, Highlighter, Text Notes, Eraser, Undo/Redo, and an offline **Visual Signature Pad** to draw, save, and stamp transparent visual signatures onto pages.
> • Non-destructive **Save a Copy** workflow keeps your original PDF untouched.
>
> **Complete Offline PDF Toolkit**
> • **Images to PDF:** Pick photos, reorder, rotate, crop, choose A4/Letter/Fit, margins, and quality.
> • **Notes to PDF:** Write formatted notes (headings, emphasis, lists) and export clean vector PDFs with full Unicode & Indic script support.
> • **Page Organizer:** Reorder, rotate, delete, or extract selected pages structurally without rasterizing text.
> • **Merge & Split:** Combine multiple PDFs (including password-protected inputs) or split by custom page ranges (`1-3, 5, 8-10`) and every N pages.
> • **Compress PDF:** Image-only optimization that keeps text sharp and selectable.
> • **Security & Metadata:** Protect or unlock PDFs with AES-256 passwords, remove Info/XMP document metadata, and add vector text watermarks.
> • **Optional App Lock:** Protect your recent documents list with Android Biometric / PIN authentication and optional screenshot privacy.
>
> *Honest Notes: Drawn signatures are visual image stamps (not certificate-based digital signatures). Metadata removal clears Info and XMP metadata fields. Editing focuses on annotations, visual signatures, and structural page tools rather than rewriting existing paragraphs.*

---

## 2. Google Play Data Safety Form Answers

| Question | Answer |
| :--- | :--- |
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data collected by your app encrypted in transit? | *N/A (No data collected or transmitted)* |
| Do you provide a way for users to request that their data is deleted? | *N/A (All data stays strictly local; uninstalling or clearing app data deletes everything)* |
| Privacy Policy URL | Host `docs/PRIVACY_POLICY.md` via GitHub Pages (e.g., `https://bharat1002.github.io/Quire-Offline-PDF-Editor/PRIVACY_POLICY`) |

---

## 3. Generating & Configuring Your Production Upload Keystore

1. Generate a secure upload keystore locally (keep it backed up safely outside git!):
   ```powershell
   keytool -genkeypair -v -keystore quire-upload-keystore.jks -keyalg RSA -keysize 2048 -validity 10000 -alias quire_upload
   ```
2. Copy `keystore.properties.example` → `keystore.properties` and fill in your credentials (`keystore.properties` and `*.jks` are already gitignored).
3. Build the signed Play Store bundle and verify all gates:
   ```powershell
   .\gradlew.bat :app:bundleRelease :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies :app:verifyNoRemoteLoadingCode :app:verify16KbSupport
   ```
4. Upload `app/build/outputs/bundle/release/app-release.aab` (~`8.14 MB`) to Google Play Console (Internal Testing track first!).
