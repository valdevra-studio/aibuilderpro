# AIBuilder Pro

A native Android AI coding studio built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, and the embedded **Valdevra Android Studio SDK (`com.valdevra.sdk`)**.

## Features

- **Valdevra Android Studio SDK (`com.valdevra.sdk`)**
  - **Agent System & Builder:** Capability-based agent registry, fluent `ValdevraAgent.builder()`, versioning/rollback, JSON import/export, and evaluation lab with secret-safe Markdown report export.
  - **Multi-Agent Orchestrator:** Bounded parallel wave execution, secret-redacted typed messaging, customizable QA/security planning, delegation depth/cycle guards, deadlock detection, mid-wave token budget guards, and Markdown report export.
  - **24-Node Workflow Engine:** DAG validator, conditional branching, bounded loops, approval gates, Quality Gate Test node, workflow cloning, and JSON/Markdown export.
  - **Scoped Memory Store:** Multi-scope persistence (`AGENT`, `PROJECT`, `SESSION`, `TASK`, `PREFERENCE`, `ARCHITECTURE`, `DECISION`, `KNOWN_ISSUE`), TTL pruning, and automatic secret rejection.
  - **Security, Quality Gate & Diagnostics:** Secret/Play-policy source auditor, 6-check independent Quality Gate (including signing/secret-file detection and advisory Compose accessibility labels), prompt-injection defense detector, Kotlin compiler/stacktrace root-cause analyzer, and honest `RemoteBuildAdapter` (dynamic settings adapter, unconfigured fallback, HTTPS-only OkHttp CI webhook adapter).
  - **Safe Patch Engine, Sessions & Artifacts:** Anchor-verified incremental patching with credential/signing path protection, prefix/suffix-trimmed diffs, and one-tap rollback with SHA-256 artifact provenance; automatic session checkpointing; and typed secret-redacted lifecycle event bus.
  - **Planner & Templates:** Requirement/architecture analyzer and 6 multi-file native Android templates.
  - **Observability:** Secret-redacted trace ring buffer, estimate-only cost reference table, and Markdown report export.
- **Studio Workspace**
  - Dedicated **Settings → Valdevra SDK** console (keeping the workspace tools hub focused on coding tools), code editor, sandboxed Terminal (`gate`, `security`, `valdevra`, `diagnose`, `plan`, `lint`, `quality`, `autofix`, `git`, `ai`), API tester, Git control, continuous generation loop with pause/resume/cancel and checkpoints, and live preview.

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
