# Valdevra Android Studio SDK Guide

**Valdevra Android Studio SDK (`com.valdevra.sdk`)** is a 100% native Android/Kotlin ecosystem embedded inside **AIBuilder Pro** and architected with clean package boundaries so third-party Android developers can adopt it independently without pulling in host UI screens (`com.example.feature.*`).

## 1. Module Architecture & Publishing Map

To keep Android builds fast and reliable in constrained environments, the SDK packages live under `app/src/main/java/com/valdevra/sdk/*` with strict dependency hygiene and zero imports from `com.example.feature.*`. When publishing to Maven Central or a private artifact repository, split along these package boundaries:

| Artifact Coordinate | Source Package | Responsibility |
| --- | --- | --- |
| `com.valdevra.sdk:valdevra-bom:1.0.0` | Platform BOM | Aligns all Valdevra SDK module versions |
| `com.valdevra.sdk:valdevra-core` | `com.valdevra.sdk.core` | `ValdevraResult`, `AgentDefinition`, `ValdevraAgent.builder()`, `ValdevraSecurityPolicy`, test/evaluation schemas |
| `com.valdevra.sdk:valdevra-agent` | `com.valdevra.sdk.agent` | `ValdevraAgentRegistry`, capability-based selection, versioning/rollback, JSON import/export, `ValdevraAgentEvaluator` |
| `com.valdevra.sdk:valdevra-orchestration` | `com.valdevra.sdk.orchestration` | `ValdevraOrchestrator`, parallel wave execution, typed secret-redacted messages, customizable QA/security planning, delegation guards, deadlock detection, mid-wave token budgets, Markdown export |
| `com.valdevra.sdk:valdevra-workflow` | `com.valdevra.sdk.workflow` | 24-node DAG model, node-pinned validator, topological executor, conditional branching, bounded loops, approval gates, Quality Gate Test node, workflow cloning, JSON & Markdown export |
| `com.valdevra.sdk:valdevra-memory` | `com.valdevra.sdk.memory` | Scoped memory (`AGENT`, `PROJECT`, `SESSION`, `TASK`, `PREFERENCE`, `ARCHITECTURE`, `DECISION`, `KNOWN_ISSUE`), TTL expiration, automatic secret rejection |
| `com.valdevra.sdk:valdevra-plugins` | `com.valdevra.sdk.plugins` | First-party plugin registry, dependency checks, diagnostics, and 12-tool registry |
| `com.valdevra.sdk:valdevra-routing` | `com.valdevra.sdk.routing` | Complexity classifier, offline-first model router, estimate-only pricing reference |
| `com.valdevra.sdk:valdevra-templates` | `com.valdevra.sdk.templates` | Native Kotlin/Compose/Room/Retrofit/Valdevra-Host project templates + honest build environment detector |
| `com.valdevra.sdk:valdevra-observability` | `com.valdevra.sdk.observability` | Secret-redacted trace ring buffer and Markdown diagnostics exporter |
| `com.valdevra.sdk:valdevra-security` | `com.valdevra.sdk.security` | Secret & Play-policy file auditor, prompt-injection defense detector |
| `com.valdevra.sdk:valdevra-diagnostics` | `com.valdevra.sdk.diagnostics` | Kotlin compiler error, Gradle dependency & Android stacktrace root-cause analyzer |
| `com.valdevra.sdk:valdevra-build` | `com.valdevra.sdk.ci` | Honest `RemoteBuildAdapter`, dynamic settings adapter, unconfigured fallback, HTTPS OkHttp CI webhook adapter |
| `com.valdevra.sdk:valdevra-patch` | `com.valdevra.sdk.patch` | `ValdevraSafePatchEngine`, strict credential/signing path hygiene, unique-anchor incremental patches, prefix/suffix-trimmed diffs, rollback snapshots with provenance |
| `com.valdevra.sdk:valdevra-artifacts` | `com.valdevra.sdk.artifacts` | `ValdevraArtifactRegistry`, SHA-256 provenance metadata, Markdown manifest export |
| `com.valdevra.sdk:valdevra-hooks` | `com.valdevra.sdk.hooks` | `ValdevraEventBus`, typed secret-redacted lifecycle events (`SharedFlow` + recent buffer) wired across agents, workflows, orchestration, patches, audits, and builds |
| `com.valdevra.sdk:valdevra-session` | `com.valdevra.sdk.session` | `ValdevraSessionManager`, bounded secret-redacted multi-step sessions & automatic checkpoints |
| `com.valdevra.sdk:valdevra-discovery` | `com.valdevra.sdk.discovery` | `ValdevraModelCatalog`, honest metadata for 10 supported provider adapters |
| `com.valdevra.sdk:valdevra-testing` | `com.valdevra.sdk.testing` | `ValdevraQualityGate`, 6 independent static/security/stub/test/secret-file/a11y verification checks & Markdown reports |
| `com.valdevra.sdk:valdevra-planner` | `com.valdevra.sdk.planner` | Complexity-scaled requirement analyzer extracting screens, models, permissions, and clarifying questions |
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
