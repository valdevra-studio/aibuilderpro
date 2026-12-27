# AIBuilder Pro

A native Android AI coding studio built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, and the embedded **Valdevra Android Studio SDK (`com.valdevra.sdk`)**.

## Features

- **Valdevra Android Studio SDK (`com.valdevra.sdk`)**
  - **VCIM-K Configuration Center & Specialist Knowledge:** `ValdevraConfigurationCenter` (`Session > Project > Global > System Default` priority, schema validation, dependency resolution, transactional apply with DataStore read-back verification, JSON import/export) and load-on-demand `ValdevraKnowledgeEngine` (8 curated Kotlin/Android reference domains explicitly labeled as retrieval rules, not trained model weights).
  - **Agent System & Builder:** 14 built-in least-privilege VCIM-K Android engineering specialists, capability-based agent registry, fluent `ValdevraAgent.builder()`, versioning/rollback, JSON import/export, and evaluation lab with typed `outputSchema` checks, provider compatibility checks, and secret-safe Markdown report export.
  - **Multi-Agent Orchestrator:** Bounded parallel wave execution, secret-redacted typed messaging, customizable QA/security planning, delegation depth/cycle guards, deadlock detection, mid-wave token budget guards, and Markdown report export.
  - **24-Node Workflow Engine:** Node-pinned DAG validator (missing/duplicate edges, Start incoming edges, dead ends, high loop caps, branch counts, and workspace path safety), conditional branching, bounded loops, approval gates, Quality Gate Test node, workflow cloning, and JSON/Markdown export.
  - **Scoped Memory Store:** Multi-scope persistence (`AGENT`, `PROJECT`, `SESSION`, `TASK`, `PREFERENCE`, `ARCHITECTURE`, `DECISION`, `KNOWN_ISSUE`), relevance-ranked retrieval, scope clearing, TTL pruning, and automatic secret rejection.
  - **Security, Quality Gate, Release Gate & Diagnostics:** Secret, hardcoded signing password, `android:debuggable="true"`, TLS, WebView JS/file access, world-accessible storage, backup, & Play-policy source auditor with Markdown export; 7-check independent Quality Gate (including signing/secret-file detection, advisory Compose accessibility labels, and Android 12+ manifest `android:exported` compliance); evidence-gated 4-stage **Release Gate** (`GENERATED` → `BUILD_VERIFIED` → `TEST_VERIFIED` → `RELEASE_READY`) with SHA-256 `sourceFingerprint` staleness invalidation, persisted `release_evidence.json`, non-debuggable manifest enforcement, and Google Play readiness checks; one-tap zero-token Android Skeleton & Self-Repair tools; prompt-injection defense detector; Kotlin/Java compiler, Compose runtime, Firebase init, `android:exported`, R8/ProGuard, signing, and fatal Logcat root-cause analyzer; and honest `RemoteBuildAdapter` (dynamic settings adapter, unconfigured fallback, HTTPS-only OkHttp CI webhook adapter).
  - **Preview SDK (`ValdevraPreviewEngine`):** Three honest preview execution modes (`COMPOSE_COMPONENT_PREVIEW`, `FULL_RUNTIME_PREVIEW`, `PHYSICAL_DEVICE_PREVIEW`), 8-stage workflow tracking (`Generate` → `Reload`), and clickable `@Preview` / `@Composable` screen target extraction with detected state fields and actions.
  - **Safe Patch Engine, Sessions & Artifacts:** Anchor-verified incremental and atomic batch patching with credential/signing path protection, prefix/suffix-trimmed diffs, and one-tap rollback with SHA-256 artifact provenance; automatic session checkpointing; and typed secret-redacted lifecycle event bus.
  - **Planner & Templates:** Requirement/architecture analyzer (with user roles, background work, and offline capability) and 10 Quality-Gate-verified native Android templates that auto-synthesize full Android Studio Gradle/Manifest/Theme/Activity/test skeletons, `gradle/wrapper/gradle-wrapper.properties`, and least-privilege `.github/workflows/android-ci.yml` on scaffold.
  - **Fast Codegen & Zero-Tokens Studio:** Tier-aware profiles for on-device LiteRT-LM, free/fast cloud APIs, and pro cloud models with bounded parallel batching, deterministic zero-token pre-specs, JSON defect repair, `ValdevraAutoRepair` workspace/editor self-repair, `ValdevraAndroidProjectSynthesizer` (balanced `dependencies {}` brace matching, root `build.gradle.kts` plugin sync, `compose = true` enforcement, `viewModel()` detection, dependency & Play-compliant permission inference), `ValdevraZeroTokenEngine` / `ValdevraZeroTokenAppGenerator` (end-to-end Room `AppRecordRepository` + `ViewModelProvider.Factory` wiring and production hardening with `RELEASE_CHECKLIST.md`), transient 429/503/timeout retries with multi-tier failover, enforced per-request timeout (`withTimeout`), and fresh KV-cache context isolation for compact offline models.
  - **Observability, Health & Budgets:** Secret-redacted trace ring buffer, live Fast Codegen telemetry & provider health cards (`HEALTHY`/`DEGRADED`/`UNAVAILABLE`) with reset control in the Ecosystem Metrics tab, cached-token estimate-only cost reference table, `ValdevraUsageTracker` with USD budget alerts, and Markdown diagnostics bundles including Quality Gate, Release Gate, and Preview SDK reports.
- **Studio Workspace**
  - Dedicated **Settings → Valdevra SDK** console (kept out of the user tools panel) with **VCIM-K Configuration Center** (one-tap Apply & Verify, Wi-Fi-only download enforcement, knowledge routing toggle, schema export), live fast-codegen & provider-health stats, **Dynamic Framework Templates** toggle (enabled by default for fast, framework-tailored starter blueprints without limiting AI architecture or creativity), Offline AI with HTTPS-only/Wi-Fi-only/storage-checked/HTTP-Range resumable/SHA-256 verified downloads, code editor with one-tap zero-token Auto-Repair, sandboxed Terminal (`gate`, `release [clear]`, `preview`, `skeleton`, `repair`, `security`, `vcimk`, `valdevra`, `diagnose`, `plan`, `lint`, `quality`, `format`, `autofix`, `git`, `ai`), API tester, Git control, continuous generation loop with pause/resume/cancel and checkpoints, Android CI scaffolding, atomic workspace storage with Zip Bomb/secret-export defenses, and Preview Studio with real device hardware telemetry, `ValdevraErrorAnalyzer` root-cause hints with one-tap Zero-Token Auto-Repair, expandable Release Gate / Play readiness checks, and an external verification evidence recorder stamped with SHA-256 source fingerprints.

## Project Structure

- `app/src/main/java/com/valdevra/sdk/` — Independent SDK packages (zero imports from `com.example.feature.*`).
- `app/src/main/java/com/example/feature/` — Native Jetpack Compose screens for AIBuilder Pro and Valdevra tools.
- `app/src/main/java/com/example/core/` — Room v3 database, storage, AI engine, continuous generation engine, and shared models.
- `app/src/test/java/` — Robolectric JVM unit and Compose UI acceptance tests.
- `docs/VALDEVRA_SDK_GUIDE.md` — SDK module map, Gradle BOM guide, and Kotlin quickstart.
- `docs/valdevra-publishing.gradle.kts` — Reference Maven Central / GitHub Packages publishing script.

## Getting Started

1. Clone this repository and open it in **Android Studio**.
2. Provide your own Firebase configuration (`app/google-services.json`) if connecting to a separate Firebase project for **Firebase AI Logic** (no `GEMINI_API_KEY` is required). See `.env.example` for details.
3. Run unit & Robolectric UI tests:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```
4. Build the debug APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```

## Security Notes

- Never commit `.env`, `local.properties`, release keystores (`*.jks`), or API keys.
- User-provided runtime credentials are stored encrypted via Android Keystore.
- `Valdevra` memory storage and observability logs automatically block/redact secret-like tokens.
- Review `app/google-services.json` before making a public fork if you intend to isolate your own Firebase project.

## CI

GitHub Actions CI (`.github/workflows/android-ci.yml`) automatically verifies the `com.valdevra.sdk` package boundary, runs `:app:testDebugUnitTest`, and builds `:app:assembleDebug`.
