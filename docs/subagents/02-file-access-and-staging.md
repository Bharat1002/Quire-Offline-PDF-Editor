# Agent 02 · SAF File Access, URI Grants & 3-Class Staging (`:core:common`)

> **Wave:** Wave 1 (Parallel with Agents 03, 04, 05, 06)  
> **Module:** `:core:common`  
> **Role:** Android Storage & I/O Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md` (Sections 1.3, 1.4, 3.2), `DECISION_LOG.md`, and `docs/spikes/FEASIBILITY_DECISIONS.md`.

---

## 1. Mission
Build the crash-safe storage boundary between Android's Storage Access Framework (SAF) providers and Quire's local PDF engines. Handle persistent, read-only, temporary, revoked, and non-seekable pipe-backed content URIs without ever buffering whole PDFs in RAM or losing completed outputs to cache eviction.

---

## 2. Exclusive Write Scope
* `:core:common/src/**` (main, test, androidTest)
* **Do NOT edit** `:core:model`, `libs.versions.toml`, module `build.gradle.kts`, `:core:database`, `:core:pdf-engine`, or `:app`.
* Export `CommonModuleFactory` for `:app`'s `QuireAppContainer`.

---

## 3. Deliverables

### 3.1 `DefaultSafUriHelper : SafUriHelper`
* Returns explicit `UriAccess(canRead, canWrite, hasPersistedReadGrant, hasPersistedWriteGrant, isTemporaryGrant)`.
* Calls `takePersistableUriPermission` **only** when incoming intent flags actually include `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`; catches `SecurityException` gracefully so temporary share URIs still open cleanly.
* Never infers writability from MIME type or filename extension; rechecks live provider grants on every reopen.
* Queries display name, byte size, and version hint (`COLUMN_LAST_MODIFIED` + size) safely via `ContentResolver` without ever logging full URIs.

### 3.2 `DefaultPdfSourceResolver : PdfSourceResolver`
* Resolves any content `Uri` to a `ResolvedPdfSource` providing a seekable `ParcelFileDescriptor` for `PdfRenderer` / PDFBox:
  1. Attempts `contentResolver.openFileDescriptor(uri, "r")` and probes seekability (e.g., `Os.lseek(fd, 0, OsConstants.SEEK_CUR)` / `statSize >= 0`).
  2. If the descriptor is a non-seekable pipe (e.g., messaging or vault provider), checks available free space (`StatFs`) and streams with a `64 KB` buffer into `cacheDir/import-spool/<uuid>.pdf`, checking `ensureActive()` per chunk and emitting `PdfOperationProgress(SPOOLING_INPUT, copied, total)`.
  3. Cleans up any spooled file when `ResolvedPdfSource.close()` is called or if cancellation/failure occurs.
* **Hard Rule:** Zero `readBytes()` calls; memory usage stays flat regardless of PDF size (tested on 100 MB input).

### 3.3 `DefaultStagingAndPendingStore : StagingAndPendingStore`
Enforces the **3-Class Storage Model (ADR-005)**:
* `cacheDir/scratch/` — disposable PDFBox scratch.
* `cacheDir/import-spool/` — disposable pipe-backed input spools.
* `cacheDir/thumbnails/` — disposable cover previews.
* `noBackupFilesDir/pending/` — **durable** validated outputs awaiting user Save a Copy / retry (never cache-evictable, never cloud-backed).
* `filesDir/signatures/` — persistent local signature PNG assets.

Implements:
* `allocatePartFile(prefix)`: creates `<uuid>.part` inside `noBackupFilesDir/pending/`.
* `promoteValidatedPart(...)`: validates `%PDF-` header & non-zero size, atomically renames `.part` → `<pendingId>.pdf` on the same filesystem, persists lightweight JSON sidecar metadata (`<pendingId>.meta.json`), and returns an **opaque `PendingPdfOutput`** (never exposing raw absolute file paths to UI!).
* `exportPendingToUri(pendingId, destinationUri, onProgress)`: streams via `64 KB` buffers to `ContentResolver.openOutputStream(destinationUri, "w")`, flushes and closes.
  * **Honest SAF failure handling (ADR-004):** If provider fails mid-write, best-effort deletes partial output if supported (`DocumentsContract.deleteDocument`), **retains the pending file** for retry, and returns `PdfError.DestinationWriteFailed`. Deletes pending file ONLY after confirmed export success.
* `cleanupStartupOrphans()`: removes abandoned `.part` files and stale `scratch/` + `import-spool/` files (> 1 hour old) without deleting valid durable pending outputs.
* `calculateDisposableCacheBytes()` & `clearDisposableCaches()`: measures/clears `cacheDir` subdirectories only (never touches `noBackupFilesDir/pending/` or `filesDir/signatures/`).

### 3.4 `DefaultQuireDispatchers : QuireDispatchers`
Provides `Dispatchers.IO`, `Dispatchers.Default`, and `Dispatchers.Main.immediate`.

---

## 4. Required Unit & Integration Tests
* `SafUriHelperTest`: persistent read/write, read-only, missing persistable flag, `SecurityException` recovery, revoked access.
* `PdfSourceResolverTest`: seekable direct path, pipe-backed streaming spool path, bounded memory on large streamed input, cancellation mid-copy deletes partial spool, low-space rejection.
* `StagingAndPendingStoreTest`: `.part` atomic promotion, opaque `PendingPdfOutput` metadata round-trip, mid-stream export failure preserves pending output for retry, successful export deletes pending file, startup orphan sweep deletes `.part` & old spools while preserving valid pending outputs.

---

## 5. Verification Command
```powershell
.\gradlew.bat :core:common:testDebugUnitTest
```
