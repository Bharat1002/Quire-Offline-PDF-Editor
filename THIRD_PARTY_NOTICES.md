# Third-Party Open-Source Notices — Quire: Offline PDF Editor

Quire is strictly offline and bundles only commercial-safe, open-source libraries with zero network/telemetry SDKs.

| Library / Artifact | License | Role in Quire |
| :--- | :--- | :--- |
| **AndroidX Core, Activity, Lifecycle, Navigation, Room, DataStore, Splashscreen, Biometric, DocumentFile, ProfileInstaller, CameraX** | Apache License 2.0 | Android 15/16 platform integration, UI navigation, local Room DB & DataStore preferences, AOT Baseline Profiles, and offline CameraX document capture. |
| **Jetpack Compose & Material 3** | Apache License 2.0 | Declarative Material 3 UI toolkit. |
| **Kotlin Standard Library, Coroutines & Serialization** | Apache License 2.0 | Language runtime, structured concurrency, type-safe navigation routes & metadata serialization. |
| **PDFBox-Android (`com.tom-roush:pdfbox-android:2.0.27.0`)** | Apache License 2.0 | Isolated offline structural PDF creation, annotation flattening, page organization, merge/split, compression, AES-256 encryption/decryption, metadata removal, and vector watermarking. |
| **BouncyCastle Provider (transitive via PDFBox-Android)** | MIT-style Bouncy Castle License | Offline cryptographic primitives for AES-256 PDF encryption/decryption. |

*Zero AGPL libraries (`iText`, `MuPDF`), zero native `PdfiumAndroid` / `OpenCV` `.so` bundles, zero ads, and zero Play Services networking libraries are included.*
