# Quire — Subagent Orchestration Runbook

> **Owner:** Main Coordinator Agent  
> **Scope:** Exact wave order, exclusive write boundaries, shared-module wiring protocol, prompt templates, and verification gates for all 14 subagents.

---

## 1. Execution Waves & Blocking Gates

Never launch a downstream wave until every upstream agent has reported exact passing Gradle command output.

| Wave | Agents | Execution | Blocking Gate |
| :--- | :--- | :--- | :--- |
| **Wave 0** | **01** (`Foundation & Feasibility`) | Sequential | `docs/spikes/FEASIBILITY_DECISIONS.md` signed off + `:core:model:test` + `:app:assembleDebug` + `:app:verifyNoInternetPermission` + `:app:verifyForbiddenSdkDependencies` |
| **Wave 1** | **02** (`:core:common`), **03** (`:core:database`), **04** (`:core:pdf-engine/reader`), **05** (`:core:pdf-engine/mutation`), **06** (`:core:ui`) | **5 Parallel Subagents** | All `:core:*` unit tests pass + `:app:assembleDebug` green |
| **Wave 2** *(MVP)* | **07** (`:feature:home`), **08** (`:feature:viewer/reader`), **09** (`:feature:viewer/annotation`), **10** (`:feature:tools/creation`) | **4 Parallel Subagents** | All MVP `:feature:*` unit tests pass + Coordinator wires `ViewerScreen` shell & `:app` NavHost |
| **Wave 3** *(v1.1)* | **11** (`:feature:tools/pages`) | Sequential after Wave 1/2 | Organizer, Merge & Split tests + independent-reader output validation pass |
| **Wave 4** *(v1.2)* | **12** (`:feature:tools/utilities`) | Sequential after Wave 3 | Compression, Encryption, Metadata & Watermark tests pass (including R8 release test) |
| **Wave 5** *(Release)* | **Coordinator** (`:app` Integration) → **13** (`QA, Perf & Release`) | Sequential | Full E2E fixture matrix on minified Release APK + Baseline Profiles + 16 KB + Privacy Audit signed off |
| **Wave 6** *(Optional)* | **14** (`Scanner & Offline Read Aloud`) | Separate post-v1 branch | Feasibility, APK size delta, 16 KB & zero-network audit approved before merge |

> **Fast MVP Shipping Option:** You can run **Wave 0 → Wave 1 → Wave 2 → Wave 5** to ship **Quire v1.0 MVP** quickly, then execute **Wave 3 (v1.1)** and **Wave 4 (v1.2)** in subsequent cycles!

---

## 2. Subagent Ownership & Zero-Collision Shared-Module Rules

| Agent | Brief | Exclusive Write Scope | Exported Integration Point |
| :--- | :--- | :--- | :--- |
| **01** | [01-foundation-and-feasibility.md](subagents/01-foundation-and-feasibility.md) | Root Gradle, `build-logic/`, `libs.versions.toml`, module stubs, `:core:model/**`, `:core:testing/**` base, `:app` shell/manifest, `docs/spikes/**`, `docs/BUILD_ENVIRONMENT.md` | Frozen contracts + `QuireAppContainer` skeleton |
| **02** | [02-file-access-and-staging.md](subagents/02-file-access-and-staging.md) | `:core:common/src/**` | `CommonModuleFactory` (`SafUriHelper`, `PdfSourceResolver`, `StagingAndPendingStore`) |
| **03** | [03-database-and-preferences.md](subagents/03-database-and-preferences.md) | `:core:database/src/**`, `:core:database/schemas/**` | `DatabaseModuleFactory` (Room + DataStore repositories) |
| **04** | [04-pdf-reading-engine.md](subagents/04-pdf-reading-engine.md) | `:core:pdf-engine/src/*/java/**/reader/**` | `reader/PdfReadEngineFactory.kt` |
| **05** | [05-pdf-mutation-engine.md](subagents/05-pdf-mutation-engine.md) | `:core:pdf-engine/src/*/java/**/mutation/**` | `mutation/PdfMutationEngineFactory.kt` + `PageRangeParser` |
| **06** | [06-core-ui-and-design-system.md](subagents/06-core-ui-and-design-system.md) | `:core:ui/src/**` | `QuireTheme`, `QuireScaffold`, dialogs, progress & reading-mode modifiers |
| **07** | [07-home-and-recents.md](subagents/07-home-and-recents.md) | `:feature:home/src/**` | `HomeRouteEntry`, `SettingsRouteEntry`, `QuireAppLockGate` |
| **08** | [08-pdf-viewer-experience.md](subagents/08-pdf-viewer-experience.md) | `:feature:viewer/src/*/java/**/reader/**` | `reader/ViewerReaderPane.kt` + `ViewerCoordinateBridge` |
| **09** | [09-annotations-signature-and-forms.md](subagents/09-annotations-signature-and-forms.md) | `:feature:viewer/src/*/java/**/annotation/**` | `annotation/AnnotationOverlayHost.kt` + `SignaturePadSheet.kt` |
| **10** | [10-pdf-creation-tools.md](subagents/10-pdf-creation-tools.md) | `:feature:tools/src/*/java/**/creation/**` | `creation/ImagesToPdfRouteEntry.kt` + `TextToPdfRouteEntry.kt` |
| **11** | [11-page-organizer-merge-split.md](subagents/11-page-organizer-merge-split.md) | `:feature:tools/src/*/java/**/pages/**` | `pages/PageOrganizerRouteEntry.kt`, `MergePdfsRouteEntry.kt`, `SplitPdfRouteEntry.kt` |
| **12** | [12-advanced-pdf-utilities.md](subagents/12-advanced-pdf-utilities.md) | `:feature:tools/src/*/java/**/utilities/**` | `utilities/CompressPdfRouteEntry.kt`, `SecurityToolsRouteEntry.kt`, `WatermarkRouteEntry.kt` |
| **13** | [13-qa-performance-and-release.md](subagents/13-qa-performance-and-release.md) | `:baselineprofile/**`, `docs/qa/**`, Coordinator-assigned E2E test suite | `TEST_MATRIX.md`, `PERFORMANCE_BASELINE.md`, `OFFLINE_PRIVACY_AUDIT.md`, `RELEASE_AUDIT_REPORT.md` |
| **14** | [14-optional-scanner-and-offline-readaloud.md](subagents/14-optional-scanner-and-offline-readaloud.md) | Post-v1 branch only (paths assigned by Coordinator after feasibility approval) | Scanner / Offline TTS feasibility note + gated feature entries |

### Critical Shared-Module Coordination Protocol
* **Zero Shared-File Edits:** When two agents share a Gradle module (`04+05` in `:core:pdf-engine`, `08+09` in `:feature:viewer`, `10+11+12` in `:feature:tools`), neither agent may edit the module's `build.gradle.kts`, `AndroidManifest.xml`, or files outside its named subpackage.
* **Thin Coordinator Shells:** In Wave 5 (or MVP integration), the Coordinator wires:
  1. `:feature:viewer`'s top-level `ViewerScreen.kt` connecting Agent 08's `ViewerReaderPane` + `ViewerCoordinateBridge` with Agent 09's `AnnotationOverlayHost` + `SignaturePadSheet`.
  2. `:app`'s `QuireAppContainer` (constructor-injecting factories from Agents 02–05) and `QuireNavHost` (connecting all `QuireRoute.*` destinations and incoming `ACTION_VIEW` / `ACTION_SEND` / `ACTION_SEND_MULTIPLE` intents).

---

## 3. Global Subagent Prompt Template

```text
You are a coding subagent for "Quire: Offline PDF Editor" (strictly offline, lightweight, Android 15+ / minSdk=35, targetSdk=36).

MANDATORY PRE-READ (read all 4 completely before editing any file):
1. ARCHITECTURE.md
2. QUIRE_MASTER_PLAN.md
3. DECISION_LOG.md
4. docs/subagents/<YOUR_BRIEF>.md (and docs/spikes/FEASIBILITY_DECISIONS.md if Wave >= 1)

STRICT RULES:
- Obey your brief's Exclusive Write Scope strictly. Never edit shared contracts, libs.versions.toml, root Gradle files, :app navigation, or another agent's subpackage.
- Never add INTERNET/network/ad/broad-storage permissions or network/analytics/cloud/Play-Services SDKs.
- Never add Hilt, WorkManager, Coil, or a new PDF library without a [DECISION_CHANGE_REQUEST].
- Never overwrite original user PDFs. Keep all file/PDF I/O off the main thread, cancellable (never swallow CancellationException), and validated in durable pending storage.
- Never log passwords, PDF text, signature bytes, or full SAF URIs.
- If a contract gap blocks you, STOP and return [CONTRACT_CHANGE_REQUEST] instead of editing :core:model yourself.

FINAL HANDOFF MUST INCLUDE:
1. Files created/modified
2. Public APIs / Factories / Route entry points exported
3. Exact Gradle test/build commands run and real pass/fail output
4. Known limitations, unsupported PDF cases, and lifecycle/temp-file notes
5. Any [CONTRACT_CHANGE_REQUEST] or [DECISION_CHANGE_REQUEST]
```

---

## 4. Contract Change Request Format

```text
[CONTRACT_CHANGE_REQUEST]
Target file / interface:
Current signature/behavior:
Proposed signature/behavior:
Why required:
Affected modules/agents:
Tests to add:
```

---

## 5. Wave Verification Commands (Windows PowerShell)

Record actual module task names in `docs/BUILD_ENVIRONMENT.md` during Wave 0; standard gates are:

```powershell
# Wave 0 Gate
.\gradlew.bat :core:model:test :app:assembleDebug :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies

# Wave 1 Gate
.\gradlew.bat :core:common:testDebugUnitTest :core:database:testDebugUnitTest :core:pdf-engine:testDebugUnitTest :core:ui:testDebugUnitTest :app:assembleDebug

# Wave 2 (MVP) Gate
.\gradlew.bat :feature:home:testDebugUnitTest :feature:viewer:testDebugUnitTest :feature:tools:testDebugUnitTest :app:assembleDebug

# Wave 5 (Release) Gate
.\gradlew.bat testDebugUnitTest :app:assembleRelease :app:bundleRelease :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies :app:verifyNoRemoteLoadingCode :app:verify16KbSupport
```

---

## 6. Git & GitHub Commit Policy

* **Canonical Remote:** `origin` → `git@github.com:Bharat1002/-Quire-Offline-PDF-Editor.git` (`main` default branch).
* **Conventional Commits Required:** Every commit uses `<type>(<scope>): <imperative summary>` with a concise body explaining *what changed*, *why*, and *which verification commands passed*:
  * `feat(viewer): ...`, `feat(home): ...`, `feat(tools): ...`
  * `fix(pdf-engine): ...`, `perf(viewer): ...`, `test(database): ...`
  * `build(gradle): ...`, `docs(plan): ...`, `chore(repo): ...`
* **Wave Commit Cadence:**
  * Subagents never force-push or push unverified WIP commits to `main`.
  * At the end of each verified wave (or approved subagent deliverable), the Coordinator reviews `git diff --stat`, runs the wave Gradle verification gate, creates clean logical commits per module/feature, and pushes to `origin/main`.
* **Never Commit Secrets or Private Docs:** Keystores (`*.jks`, `*.keystore`, `local.properties`) and private/copyrighted PDFs are strictly excluded from git.
