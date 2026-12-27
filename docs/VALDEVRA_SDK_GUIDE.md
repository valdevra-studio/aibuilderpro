# Valdevra Android Studio SDK Guide

**Valdevra Android Studio SDK (`com.valdevra.sdk`)** is a 100% native Android/Kotlin ecosystem embedded inside **AIBuilder Pro** and architected with clean package boundaries so third-party Android developers can adopt it independently without pulling in host UI screens (`com.example.feature.*`).

## 1. Module Architecture & Publishing Map

To keep Android builds fast and reliable in constrained environments, the SDK packages live under `app/src/main/java/com/valdevra/sdk/*` with strict dependency hygiene and zero imports from `com.example.feature.*`. When publishing to Maven Central or a private artifact repository, split along these package boundaries:

| Artifact Coordinate | Source Package | Responsibility |
| --- | --- | --- |
| `com.valdevra.sdk:valdevra-bom:1.0.0` | Platform BOM | Aligns all Valdevra SDK module versions |
| `com.valdevra.sdk:valdevra-core` | `com.valdevra.sdk.core` | `ValdevraResult`, `AgentDefinition`, `ValdevraAgent.builder()`, `ValdevraSecurityPolicy`, test/evaluation schemas |
| `com.valdevra.sdk:valdevra-agent` | `com.valdevra.sdk.agent` | `ValdevraAgentRegistry` (14 built-in least-privilege VCIM-K Android engineering specialists), capability-based selection, versioning/rollback, JSON import/export, `ValdevraAgentEvaluator` (typed `outputSchema` checks & provider compatibility) |
| `com.valdevra.sdk:valdevra-config` | `com.valdevra.sdk.config` | `ValdevraConfigurationCenter` & `ValdevraSettingsRegistry`: 44 VCIM-K setting schemas, validation, dependency resolution, `Session > Project > Global > System Default` priority, transactional apply with read-back verification, change history, and JSON import/export |
| `com.valdevra.sdk:valdevra-intelligence` | `com.valdevra.sdk.intelligence` | `ValdevraKnowledgeEngine`: lightweight load-on-demand Kotlin/Android/Compose/Gradle/Architecture/Security/Testing/Release reference router with explicit `CURATED_RETRIEVAL_REFERENCE` provenance (not trained weights) and prompt budget caps |
| `com.valdevra.sdk:valdevra-orchestration` | `com.valdevra.sdk.orchestration` | `ValdevraOrchestrator`, parallel wave execution, typed secret-redacted messages, customizable QA/security planning, delegation guards, deadlock detection, mid-wave token budgets, Markdown export |
| `com.valdevra.sdk:valdevra-workflow` | `com.valdevra.sdk.workflow` | 24-node DAG model, node-pinned validator (dead ends, duplicate edges, loop caps, branch checks, workspace path safety), topological executor, conditional branching, bounded loops, approval gates, Quality Gate Test node, workflow cloning, JSON & Markdown export |
| `com.valdevra.sdk:valdevra-memory` | `com.valdevra.sdk.memory` | Scoped memory (`AGENT`, `PROJECT`, `SESSION`, `TASK`, `PREFERENCE`, `ARCHITECTURE`, `DECISION`, `KNOWN_ISSUE`), relevance-ranked retrieval, scope clearing, TTL expiration, automatic secret rejection |
| `com.valdevra.sdk:valdevra-plugins` | `com.valdevra.sdk.plugins` | First-party + custom plugin registry, semantic version compatibility, dependency-safe deactivation, agent tool authorization checks, Markdown export, and 12-tool registry |
| `com.valdevra.sdk:valdevra-routing` | `com.valdevra.sdk.routing` | Complexity classifier, health-aware failover model router, cached-token estimate-only pricing reference, and `ValdevraUsageTracker` with live `ProviderHealthRecord` tracking and budget alerts |
| `com.valdevra.sdk:valdevra-codegen` | `com.valdevra.sdk.codegen` | `ValdevraCodegenEngine`, `ValdevraAutoRepair` (zero-token think-tag/fence/package/import/brace repair & `autoRepairWorkspace`), `ValdevraAndroidProjectSynthesizer` (balanced `dependencies {}` matching, root plugin sync, `compose = true` enforcement, `viewModel()` detection, KSP, dependency & Play-compliant permission inference), and `ValdevraZeroTokenEngine` / `ValdevraZeroTokenAppGenerator` (with wired Room `AppRecordRepository` & `ViewModelProvider.Factory`) |
| `com.valdevra.sdk:valdevra-templates` | `com.valdevra.sdk.templates` | 10 native Kotlin/Compose/Room/Retrofit/Auth/Notifications/Clean/Chat/Dashboard/Valdevra-Host templates (auto-completed to full Android Studio projects on scaffold) + honest build environment detector |
| `com.valdevra.sdk:valdevra-observability` | `com.valdevra.sdk.observability` | Secret-redacted trace ring buffer and Markdown diagnostics exporter |
| `com.valdevra.sdk:valdevra-security` | `com.valdevra.sdk.security` | Secret, signing password, `android:debuggable="true"`, TLS, WebView, storage, & Play-policy file auditor with Markdown export, plus prompt-injection defense detector |
| `com.valdevra.sdk:valdevra-diagnostics` | `com.valdevra.sdk.diagnostics` | Kotlin/Java compiler error, Gradle dependency, Jetpack Compose runtime, and fatal Android Logcat stacktrace root-cause analyzer with related stack frames and Markdown reporting |
| `com.valdevra.sdk:valdevra-build` | `com.valdevra.sdk.ci` | Honest `RemoteBuildAdapter`, dynamic settings adapter, unconfigured fallback, HTTPS OkHttp CI webhook adapter |
| `com.valdevra.sdk:valdevra-patch` | `com.valdevra.sdk.patch` | `ValdevraSafePatchEngine`, strict credential/signing path hygiene, atomic batch patches, unique-anchor incremental patches, prefix/suffix-trimmed diffs, rollback snapshots with provenance |
| `com.valdevra.sdk:valdevra-artifacts` | `com.valdevra.sdk.artifacts` | `ValdevraArtifactRegistry`, SHA-256 provenance metadata, Markdown manifest export |
| `com.valdevra.sdk:valdevra-hooks` | `com.valdevra.sdk.hooks` | `ValdevraEventBus`, typed secret-redacted lifecycle events (`SharedFlow` + recent buffer) wired across agents, workflows, orchestration, patches, audits, host AI calls, provider failovers, and autonomous builds |
| `com.valdevra.sdk:valdevra-session` | `com.valdevra.sdk.session` | `ValdevraSessionManager`, bounded secret-redacted multi-step sessions & automatic checkpoints |
| `com.valdevra.sdk:valdevra-discovery` | `com.valdevra.sdk.discovery` | `ValdevraModelCatalog`, honest metadata (streaming, structured JSON, vision/modalities) for 10 supported provider adapters with capability filtering |
| `com.valdevra.sdk:valdevra-preview` | `com.valdevra.sdk.preview` | `ValdevraPreviewEngine`, 3 honest preview execution modes (`COMPOSE_COMPONENT_PREVIEW`, `FULL_RUNTIME_PREVIEW`, `PHYSICAL_DEVICE_PREVIEW`), 8-stage workflow tracking, and `@Preview` / `@Composable` screen/state/action extraction |
| `com.valdevra.sdk:valdevra-testing` | `com.valdevra.sdk.testing` | `ValdevraQualityGate` (7 independent checks including Android 12+ `android:exported` hygiene) and `ValdevraReleaseGate` (4 evidence-gated lifecycle stages `GENERATED` → `BUILD_VERIFIED` → `TEST_VERIFIED` → `RELEASE_READY`, Play readiness checklist including non-debuggable manifest check, and SHA-256 `sourceFingerprint` staleness detection) |
| `com.valdevra.sdk:valdevra-planner` | `com.valdevra.sdk.planner` | Complexity-scaled requirement analyzer extracting screens, models, user roles, background work, offline capability, permissions, clarifying questions, and Markdown plans |
| `com.valdevra.sdk:valdevra-persistence` | `com.valdevra.sdk.persistence` | Room DAO adapters implementing the SDK backend interfaces |

See `docs/valdevra-publishing.gradle.kts` for the reference Maven Publish, Sources JAR, POM metadata, and GPG signing setup.

## 2. Gradle Integration (Consumer Apps)

```kotlin
dependencies {
    implementation(platform("com.valdevra.sdk:valdevra-bom:1.0.0"))
    implementation("com.valdevra.sdk:valdevra-core")
    implementation("com.valdevra.sdk:valdevra-agent")
    implementation("com.valdevra.sdk:valdevra-workflow")
    implementation("com.valdevra.sdk:valdevra-memory")
    implementation("com.valdevra.sdk:valdevra-plugins")
    implementation("com.valdevra.sdk:valdevra-observability")
}
```

## 3. Kotlin Quickstart

```kotlin
val valdevra = Valdevra.builder(context)
    .securityPolicy(
        ValdevraSecurityPolicy(
            allowSensitiveWithoutApproval = false,
            blockSecretStorageInMemory = true,
            enforceToolPermissionChecks = true,
            redactSecretsInLogs = true
        )
    )
    .build()

// Build a least-privilege specialist agent
val coder = ValdevraAgent.builder()
    .name("AndroidCodingAgent")
    .capabilities(AgentCapability.KOTLIN, AgentCapability.COMPOSE, AgentCapability.TESTING)
    .permissions(
        AgentPermission.FILE_READ,
        AgentPermission.FILE_WRITE,
        AgentPermission.RUN_LINTER,
        AgentPermission.MEMORY_READ
    )
    .tools("list_files", "read_file", "apply_patch", "run_linter")
    .build()

// Persist and evaluate
valdevra.ensureHydrated()
val saved = valdevra.agentRegistry.save(coder, "Initial specialist")
val best = valdevra.agentRegistry.findBestAgentFor(setOf(AgentCapability.COMPOSE))
```

## 4. Security & Honesty Guarantees

- **Least-privilege enforcement:** Tool permissions are validated explicitly on agents and plugins.
- **Secret blocking:** `ValdevraMemoryStore.remember(...)` rejects API keys, bearer tokens, and private keys before persistence.
- **Log redaction:** `ValdevraObservability` and `ValdevraAgentEvaluator` redact secret-like tokens automatically.
- **Honest build reporting:** `ValdevraBuildEnvDetector` inspects `java.home`, `ANDROID_SDK_ROOT`, and Gradle availability on the device and reports truthfully when export/remote CI is required.
- **Cost transparency:** `ValdevraModelRouter.estimateCostUsd(...)` is labeled estimate-only from a static reference table; recorded provider usage lives in Room `usage_metrics`.

## 5. Verified Implementation Status & Known Limitations

Every subsystem reports status honestly — generated projects stay at `GENERATED` until real Gradle/CI compilation, test execution, and signing evidence are recorded.

| Capability | Status | Verification / External Requirement |
| --- | --- | --- |
| Requirement Analyzer & Project Architecture Planner | Implemented | Verified in unit tests (`ValdevraSdkAcceptanceTest`) |
| Zero-Tokens Native Android App Generator & Synthesizer | Implemented | Verified (Calculator, Room Task Manager, REST API, Compose M3, 7/7 Quality Gate) |
| Zero-Tokens Auto-Repair & Inline Manifest Hardening | Implemented | Verified (strips inline broad storage permissions, enforces HTTPS & `android:exported`, R8 minify + shrinking) |
| Security Auditor (Secrets, TLS, DCL, WebView, SQLi, Play Policy) | Implemented | Verified with comment-safe scanning and Markdown reports |
| Quality Gate (7 Checks) & Release Gate (4 Lifecycle Stages) | Implemented | Verified with SHA-256 `sourceFingerprint` staleness invalidation |
| Preview SDK Mode A (`COMPOSE_COMPONENT_PREVIEW`) | Implemented | Extracts `@Composable` screens, `@Preview` annotations, actions & state hooks |
| Preview SDK Mode B/C (Full Emulator / Physical Device APK Install) | Blocked by external runtime | Requires Android Studio/emulator, connected physical device, or Remote CI build server |
| On-Device Signed APK / AAB Compilation | Blocked by external runtime | Export ZIP to Android Studio or trigger HTTPS Remote CI webhook (`.github/workflows/android-ci.yml`) |
| On-Device LiteRT-LM Local Inference | Partially implemented | Engine wired (`LiteRtOfflineEngine`); requires user-supplied/imported `.litertlm` model weights |
| Independent Valdevra Model Weights Training | Not implemented in-app | Requires external GPU training cluster, licensed corpus, evaluation harness, and quantized export |
| VCIM-K Configuration Center & Specialist Knowledge | Implemented | Exposed on `Valdevra.configurationCenter`, enforced in `UnifiedAiEngine`, `AutonomousBuilderEngine`, and `LiteRtOfflineEngine` (retrieval references, not trained weights) |
| Maven Central Publication | Reference script only | Use `docs/valdevra-publishing.gradle.kts` with verified signing keys outside source control |

