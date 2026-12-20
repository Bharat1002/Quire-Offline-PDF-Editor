# Agent 03 · Local Database, Preferences & Library Metadata (`:core:database`)

> **Wave:** Wave 1 (Parallel with Agents 02, 04, 05, 06)  
> **Module:** `:core:database`  
> **Role:** Local Persistence Engineer  
> **Prerequisites:** Read `ARCHITECTURE.md`, `DECISION_LOG.md`, and confirm Wave 0 completed.

---

## 1. Mission
Implement Quire's lean, versioned, strictly offline local persistence layer in `:core:database` using Room (with KSP schema export) and Preferences DataStore. Store only document references, reading progress, bookmarks, signature metadata, and preferences—never PDF bytes and never PDF passwords.

---

## 2. Exclusive Write Scope
* `:core:database/src/**`, `:core:database/schemas/**`
* **Do NOT edit** `:core:model`, `:core:common`, `libs.versions.toml`, `:app`, or feature modules.
* Export `DatabaseModuleFactory` for `:app`'s `QuireAppContainer` (constructor injection; **no Hilt, no WorkManager**).

---

## 3. Schema & Repository Specifications

### 3.1 Room Database (`QuireDatabase`, `version = 1`, `exportSchema = true`)
Configure KSP `room.schemaLocation` to export versioned JSON schemas into `:core:database/schemas/` for migration testing.

1. **`recent_documents` (`RecentDocumentEntity`):**
   * `uriString: String` (`@PrimaryKey`, opaque — never log!)
   * `displayName: String`, `mimeType: String`
   * `fileSizeBytes: Long?`, `pageCount: Int?`
   * `lastReadPageIndex: Int` (0-based), `lastOpenedEpochMs: Long` (indexed DESC)
   * `isFavorite: Boolean` (indexed)
   * `accessState: String` (`DocumentAccessState` enum name)
   * `thumbnailKey: String?`, `sourceVersionHint: String?`
2. **`bookmarks` (`BookmarkEntity`):**
   * `id: Long` (`@PrimaryKey(autoGenerate = true)`)
   * `documentUri: String` (indexed; unique composite index on `(documentUri, pageIndex)`)
   * `pageIndex: Int` (0-based), `label: String`, `createdEpochMs: Long`
3. **`saved_signatures` (`SignatureEntity`):**
   * `id: Long` (`@PrimaryKey(autoGenerate = true)`)
   * `label: String`, `assetKey: String` (relative filename inside `signaturesDir()`, NEVER a raw BLOB in Room!), `aspectRatio: Float`, `createdEpochMs: Long`

### 3.2 Repository Implementations
1. **`RecentDocumentRepository`:**
   * `observeRecents(query: String, favoritesOnly: Boolean): Flow<List<RecentDocument>>` — parameterized case-insensitive `LIKE` search + explicit favorites toggle, sorted by `lastOpenedEpochMs DESC`.
   * `upsertOpenedDocument(...)`: preserves existing `isFavorite` and `lastReadPageIndex` when reopening a known URI; clamps `lastReadPageIndex` only if `pageCount` shrank.
   * `markAccessState(uriString, state)`: marks revoked/temporary URIs unavailable without erasing user history.
   * `remove(uriString)`: deletes Room recent row + associated bookmarks + disposable thumbnail file; **NEVER deletes the user's external PDF**.
2. **`BookmarkRepository`:**
   * `observeBookmarks(documentUri)` ordered by `pageIndex ASC`.
   * `toggleBookmark(documentUri, pageIndex, defaultLabel)` inside a Room transaction returning `Boolean` (added vs removed).
   * `remapBookmarksForDocument(documentUri, oldToNewPageMap: Map<Int, Int?>)`: remaps bookmarks when pages are reorganized and clears deleted-page entries cleanly.
3. **`SignatureRepository`:**
   * `saveSignature(label, pngBytes, aspectRatio)`: validates PNG signature bytes, writes atomically (`.tmp` → rename) to `StagingAndPendingStore.signaturesDir()` on `dispatchers.io`, then inserts Room row; cleans up file if DB insert fails.
   * `deleteSignature(id)`: removes Room row AND physical PNG file together; reconciles orphaned files cleanly.
4. **`PreferencesRepository` (`DataStore<Preferences>`):**
   * Stores `themeMode`, `useDynamicColor`, `defaultReadingMode`, `keepScreenOnWhileReading`, `hideFromRecentsScreenshot`, `appLockEnabled`.
   * Recovers from corrupt DataStore `IOException` by emitting default `UserPreferences()`.
   * **Hard Rule:** Never store PDF passwords in Room or DataStore.

---

## 4. Required Unit Tests (`:core:database/src/test/`)
* `RecentDocumentRepositoryTest`: upsert preserves favorite & last page, clamps reduced page count, search & favorites filtering (verified via Turbine), `markAccessState`, remove cascades bookmarks without touching external files.
* `BookmarkRepositoryTest`: transactional toggle, unique `(documentUri, pageIndex)` constraint, page remapping after page deletion/reorder.
* `SignatureRepositoryTest`: atomic file + row write, clean delete of both file and row, failure rollback leaves no orphan file.
* `PreferencesRepositoryTest`: every toggle persists and emits accurately; corrupt DataStore gracefully emits defaults.

---

## 5. Verification Command
```powershell
.\gradlew.bat :core:database:testDebugUnitTest
```
