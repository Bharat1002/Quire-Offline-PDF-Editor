# Quire — Architecture Decision Log (ADRs)

Record every material architectural, dependency, and scope decision here. Subagents may propose changes using the template below, but **must never silently override an Accepted or Frozen decision**.

| ID | Decision | Status | Rationale & Trigger to Revisit |
| :--- | :--- | :--- | :--- |
| **ADR-001** | Android 15+ exclusive (`minSdk = 35`, `compileSdk = 36`, `targetSdk = 36`) | **Accepted** | Eliminates pre-API-35 compat shims and aligns with Play Store's API 36 mandate (Aug 31, 2026). Revisit only if product audience changes. |
| **ADR-002** | Strict Zero-Network binary (no `INTERNET`, no telemetry/ads/cloud/Play-Services OCR) | **Accepted** | Core product promise. Enforced via `verifyNoInternetPermission`, `verifyForbiddenSdkDependencies`, and source scans. |
| **ADR-003** | SAF URIs & Photo Picker only; zero broad storage permissions (`MANAGE_EXTERNAL_STORAGE` forbidden) | **Accepted** | Privacy-first & Play policy compliant. Never crawl device storage; handle pipe-backed and temporary URIs safely. |
| **ADR-004** | Non-destructive editing in MVP: never overwrite original PDFs in place | **Accepted** | Generic Android SAF providers do not guarantee atomic replacement or rollback. Always stage locally, validate, and export via **Save a Copy**. |
| **ADR-005** | 3-class storage separation (`LruCache` / `cacheDir` disposable / `noBackupFilesDir/pending` durable) | **Accepted** | Android may evict `cacheDir` at any time. Pending completed outputs must survive cache eviction and process death until exported or discarded. |
| **ADR-006** | Platform Android 15 `PdfRenderer` V2 is the default reader/render primitive behind `PdfReadEngine` | **Provisional** | Must pass Wave 0 reader spike (password `LoadParams`, `searchText`, `selectContent`, AcroForms, `write()`, pipe spooling, 100 MB stress). |
| **ADR-007** | Jetpack `androidx.pdf` (`pdf-compose`, `EditablePdfViewerFragment`) & `androidx.ink` are spike-gated | **Provisional** | `PdfViewer` Compose is `@ExperimentalPdfApi` (with newer AGP/SDK checks needed); `EditablePdfViewerFragment` requires `@RequiresExtension(S, 18)`; `androidx.ink` bundles native `.so` files requiring 16 KB & size audit. |
| **ADR-008** | `com.tom-roush:pdfbox-android` (`2.0.27.0`) isolated behind `PdfMutationEngine` | **Provisional** | Apache 2.0, but last release was Jan 2023. Must pass Wave 0 spike (operations, AES-256 compatibility, malformed PDFs, minimal R8 rules, APK delta). |
| **ADR-009** | Manual constructor injection (`QuireAppContainer`); **no Hilt** by default | **Accepted** | Keeps APK size, DEX count, build times, and startup overhead minimal. Hilt may be proposed only via ADR with measured benefit. |
| **ADR-010** | **No WorkManager** solely for cache cleanup; **no Coil** by default | **Accepted** | Startup + post-op cleanup + `onTrimMemory` avoids WorkManager's extra SQLite DB/services; platform `BitmapFactory` + byte-capped `LruCache` avoids image-loader overhead. Add either only when a feature proves concrete need. |
| **ADR-011** | Honest MVP "Editor" boundary: no arbitrary existing-text editing, no fake redaction, no cryptographic digital certificates, no full XFA, no OCR | **Accepted** | Visual signature stamps are clearly labeled as image stamps. White-box overlays are never called "redaction". Advanced features require dedicated engineering specs. |
| **ADR-012** | Size, TTID, frame-time, and PSS targets are **provisional stretch goals** until measured on real devices | **Accepted** | Measure vertical-slice Release APK on named API 35 & API 36 devices first (`docs/qa/PERFORMANCE_BASELINE.md`), then freeze hard release regression thresholds. |
| **ADR-013** | AGP `8.9.0+` floor & fresh 2026 dependency resolution in Wave 0 | **Accepted** | Android 16 (`compileSdk = 36`) requires AGP 8.9.0+. Wave 0 validates a mutually compatible release set and records it in `docs/BUILD_ENVIRONMENT.md`. |

---

## Decision Change Request Template

```text
[DECISION_CHANGE_REQUEST]
ID: ADR-xxx (or NEW)
Current decision:
Proposed decision:
Why the current decision blocks the feature or degrades quality:
Affected modules/files:
APK size / native .so / 16 KB / license / offline impact:
Verification tests required:
```
