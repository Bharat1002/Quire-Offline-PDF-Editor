# Quire: Offline PDF Editor — Canonical Engineering Pack (v3.1)

**Quire** is a strictly offline, lightweight, Android 15+ native PDF reader and editor (`minSdk = 35`, `compileSdk = 36`, `targetSdk = 36`).

This directory holds the canonical engineering plan, architectural contracts, decision log, platform verification notes, and 14 non-overlapping subagent briefs designed for parallel AI-assisted development.

---

## Reading Order

1. **[QUIRE_MASTER_PLAN.md](QUIRE_MASTER_PLAN.md)** — Product definition, strict MVP scope & exclusions, roadmap (v1.0 → v1.2+), performance strategy, and release gates.
2. **[ARCHITECTURE.md](ARCHITECTURE.md)** — Single source of truth for invariants, 3-class storage, SAF & staging semantics, frozen Kotlin contracts, R8/security policies, and module boundaries.
3. **[DECISION_LOG.md](DECISION_LOG.md)** — Recorded Architecture Decision Records (ADRs) that cannot silently drift during implementation.
4. **[docs/PLATFORM_AND_LIBRARY_REVIEW.md](docs/PLATFORM_AND_LIBRARY_REVIEW.md)** — Verified Android 15/16, `PdfRenderer`, `androidx.pdf`, `androidx.ink`, `PDFBox-Android`, and 16 KB page-size facts (checked December 20, 2026).
5. **[docs/SUBAGENT_RUNBOOK.md](docs/SUBAGENT_RUNBOOK.md)** — Wave execution DAG, exclusive write scopes, shared-module wiring rules, prompt templates, and Coordinator gates.
6. **[docs/subagents/](docs/subagents/)** — 14 granular subagent briefs (`01` through `14`), each with explicit file ownership, contracts, tests, and handoff criteria.

---

## Key Architectural Highlights (v3.1)

* **Android 15+ Native & Lean:** `minSdk = 35`, `compileSdk = 36`, `targetSdk = 36`, AGP `8.9.0+` (selected & verified during Wave 0).
* **Minimal Dependency Footprint:** Manual constructor injection (`QuireAppContainer`) instead of Hilt; startup + `onTrimMemory` cleanup instead of WorkManager; platform `BitmapFactory` + byte-capped `LruCache` instead of heavy image-loader stacks.
* **Feasibility-Gated Library Adoption:** `androidx.pdf:pdf-compose` (`@ExperimentalPdfApi`), `EditablePdfViewerFragment` (`@RequiresExtension(S, 18)`), `androidx.ink` (native `.so` 16 KB audit), and `pdfbox-android` (`2.0.27.0`, Jan 2023) must pass Wave 0 spikes (`docs/spikes/FEASIBILITY_DECISIONS.md`) before broad feature coding starts.
* **3-Class Safe Storage & Non-Destructive Save:** Disposable scratch/spools live in `cacheDir/`; durable pending outputs awaiting user save/retry live in `noBackupFilesDir/pending/`; original user PDFs are **never overwritten in MVP** (always **Save a Copy** via SAF).
* **Strict Zero-Network Guarantee:** Zero `INTERNET` or telemetry permissions/SDKs enforced by merged-manifest and runtime-classpath Gradle tasks, paired with honest UI copy clarifying that third-party SAF providers are outside Quire's network boundary.

> **Archive Notice:** [archive/offline_android_pdf_app_blueprint.md](archive/offline_android_pdf_app_blueprint.md) is preserved for history only (it targeted `minSdk = 28` and older dependencies). **Subagents must never use archived files as live instructions.**
