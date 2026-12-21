package com.example.feature.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.core.ai.DiscoveredModel
import com.example.core.common.AiProviderType
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark

data class ProviderUiSpec(
    val provider: AiProviderType,
    val shortName: String,
    val tagline: String,
    val badge: String,
    val icon: ImageVector,
    val accent: Color,
    val consoleUrl: String,
    val keyFormatHint: String,
    val setupSteps: List<String>,
    val billingNote: String,
    val starterModels: List<DiscoveredModel>
)

object ProviderGuideCatalog {

    val bestEightProviders: List<AiProviderType> = listOf(
        AiProviderType.OPENAI,
        AiProviderType.ANTHROPIC,
        AiProviderType.GEMINI_API,
        AiProviderType.DEEPSEEK,
        AiProviderType.MISTRAL,
        AiProviderType.XAI,
        AiProviderType.GROQ,
        AiProviderType.OPENROUTER
    )

    private val specs: Map<AiProviderType, ProviderUiSpec> = mapOf(
        AiProviderType.FIREBASE_GEMINI to ProviderUiSpec(
            provider = AiProviderType.FIREBASE_GEMINI,
            shortName = "Built-in Gemini",
            tagline = "Zero-key Firebase AI Logic",
            badge = "BUILT-IN",
            icon = Icons.Rounded.AutoAwesome,
            accent = ElectricCyan,
            consoleUrl = "https://console.firebase.google.com/",
            keyFormatHint = "No manual API key required (secured by Firebase App Check)",
            setupSteps = listOf(
                "Built-in Gemini works out of the box with no API key entry needed.",
                "Authentication and quota protection are handled automatically by Firebase App Check.",
                "Select any Gemini model above and tap Test API to verify live latency.",
                "If you want higher personal quotas or custom billing, select Google Gemini (API Key) from the 8 providers."
            ),
            billingNote = "Included directly for studio coding, chat, and automatic fallback.",
            starterModels = listOf(
                DiscoveredModel("gemini-4-hydrogen", "Gemini 4 Hydrogen (Default)", 1_000_000),
                DiscoveredModel("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite (Fast)", 1_000_000),
                DiscoveredModel("gemini-3.8-flash", "Gemini 3.8 Flash", 1_000_000),
                DiscoveredModel("gemini-4-argon", "Gemini 4 Argon (Deep Reasoning)", 1_000_000)
            )
        ),
        AiProviderType.OPENAI to ProviderUiSpec(
            provider = AiProviderType.OPENAI,
            shortName = "OpenAI",
            tagline = "GPT-4o, o3 & Codex",
            badge = "GPT",
            icon = Icons.Rounded.SmartToy,
            accent = EmeraldSuccess,
            consoleUrl = "https://platform.openai.com/api-keys",
            keyFormatHint = "sk-proj-... or sk-...",
            setupSteps = listOf(
                "Sign in to the OpenAI Developer Platform at platform.openai.com.",
                "Open Settings → Billing and add a payment method or prepaid API credits.",
                "Navigate to Dashboard → API Keys (or platform.openai.com/api-keys).",
                "Click 'Create new secret key', give it a name such as 'AIBuilder Pro', and leave permissions on All.",
                "Copy the generated sk-... key immediately and paste it into the API Key box below."
            ),
            billingNote = "Requires prepaid API credits on platform.openai.com (separate from ChatGPT Plus).",
            starterModels = listOf(
                DiscoveredModel("gpt-4o", "GPT-4o", 128_000),
                DiscoveredModel("gpt-4o-mini", "GPT-4o Mini", 128_000),
                DiscoveredModel("o3-mini", "o3-mini Reasoning", 200_000),
                DiscoveredModel("gpt-4.1", "GPT-4.1", 1_000_000)
            )
        ),
        AiProviderType.ANTHROPIC to ProviderUiSpec(
            provider = AiProviderType.ANTHROPIC,
            shortName = "Anthropic",
            tagline = "Claude Sonnet & Opus",
            badge = "CLAUDE",
            icon = Icons.Rounded.Psychology,
            accent = AmberWarning,
            consoleUrl = "https://console.anthropic.com/settings/keys",
            keyFormatHint = "sk-ant-api03-...",
            setupSteps = listOf(
                "Create or sign in to your account at console.anthropic.com.",
                "Go to Settings → Billing to claim starter credits or add prepaid funds.",
                "Open Settings → API Keys and click 'Create Key'.",
                "Select your workspace, enter a descriptive name, and confirm creation.",
                "Copy the sk-ant-... key right away (it is shown only once) and save it in AIBuilder Pro."
            ),
            billingNote = "Console API billing is separate from Claude Pro web subscriptions.",
            starterModels = listOf(
                DiscoveredModel("claude-3-7-sonnet-latest", "Claude 3.7 Sonnet", 200_000),
                DiscoveredModel("claude-3-5-sonnet-latest", "Claude 3.5 Sonnet", 200_000),
                DiscoveredModel("claude-3-5-haiku-latest", "Claude 3.5 Haiku", 200_000)
            )
        ),
        AiProviderType.GEMINI_API to ProviderUiSpec(
            provider = AiProviderType.GEMINI_API,
            shortName = "Gemini API",
            tagline = "1M+ Context & Flash/Pro",
            badge = "GEMINI",
            icon = Icons.Rounded.AutoAwesome,
            accent = ElectricCyan,
            consoleUrl = "https://aistudio.google.com/apikey",
            keyFormatHint = "AIzaSy...",
            setupSteps = listOf(
                "Sign in with your Google account at aistudio.google.com.",
                "Click 'Get API key' in the left sidebar (aistudio.google.com/apikey).",
                "Tap 'Create API key' and choose an existing Google Cloud project or create a new one.",
                "Copy the generated AIza... key and paste it into the API Key input below.",
                "Tap 'Fetch All Models' to load every available Gemini and Gemma model on your project."
            ),
            billingNote = "Generous free tier available in supported regions; link Cloud Billing for higher RPM limits.",
            starterModels = listOf(
                DiscoveredModel("gemini-2.5-flash", "Gemini 2.5 Flash", 1_048_576),
                DiscoveredModel("gemini-2.5-pro", "Gemini 2.5 Pro", 1_048_576),
                DiscoveredModel("gemini-2.0-flash", "Gemini 2.0 Flash", 1_048_576)
            )
        ),
        AiProviderType.DEEPSEEK to ProviderUiSpec(
            provider = AiProviderType.DEEPSEEK,
            shortName = "DeepSeek",
            tagline = "DeepSeek V3 & R1 Coder",
            badge = "R1/V3",
            icon = Icons.Rounded.Code,
            accent = IndigoSpark,
            consoleUrl = "https://platform.deepseek.com/api_keys",
            keyFormatHint = "sk-...",
            setupSteps = listOf(
                "Sign in at platform.deepseek.com using Google or email.",
                "Check Top up / Usage to ensure your API balance is active.",
                "Open API Keys (platform.deepseek.com/api_keys) and tap 'Create new API key'.",
                "Name the key and copy the sk-... secret immediately.",
                "Paste the key below, save it to Keystore, and tap Fetch All Models."
            ),
            billingNote = "Ultra-low token pricing for coding and R1 reasoning tasks.",
            starterModels = listOf(
                DiscoveredModel("deepseek-chat", "DeepSeek Chat (V3)", 64_000),
                DiscoveredModel("deepseek-reasoner", "DeepSeek Reasoner (R1)", 64_000)
            )
        ),
        AiProviderType.MISTRAL to ProviderUiSpec(
            provider = AiProviderType.MISTRAL,
            shortName = "Mistral AI",
            tagline = "Codestral & Mistral Large",
            badge = "MISTRAL",
            icon = Icons.Rounded.Terminal,
            accent = AmberWarning,
            consoleUrl = "https://console.mistral.ai/api-keys",
            keyFormatHint = "32+ character token",
            setupSteps = listOf(
                "Sign in to La Plateforme at console.mistral.ai.",
                "Activate the free Experiment plan or add billing under Workspace → Billing.",
                "Go to API Keys (console.mistral.ai/api-keys) and click 'Create new key'.",
                "Optional: set an expiration date, confirm, and copy the key.",
                "Paste it into the API Key box below and test your connection."
            ),
            billingNote = "Offers a free Experiment tier with rate limits, plus pay-as-you-go Scale tier.",
            starterModels = listOf(
                DiscoveredModel("mistral-large-latest", "Mistral Large", 128_000),
                DiscoveredModel("codestral-latest", "Codestral", 256_000),
                DiscoveredModel("mistral-small-latest", "Mistral Small", 128_000)
            )
        ),
        AiProviderType.XAI to ProviderUiSpec(
            provider = AiProviderType.XAI,
            shortName = "xAI Grok",
            tagline = "Grok Models & Real-Time",
            badge = "GROK",
            icon = Icons.Rounded.Explore,
            accent = ElectricCyan,
            consoleUrl = "https://console.x.ai/",
            keyFormatHint = "xai-...",
            setupSteps = listOf(
                "Sign in to the xAI Cloud Console at console.x.ai.",
                "Set up a team and add prepaid credits under Billing.",
                "Select API Keys from the left navigation and click 'Create API Key'.",
                "Ensure chat/completion endpoints are enabled for the key.",
                "Copy the xai-... key and paste it into AIBuilder Pro."
            ),
            billingNote = "Requires xAI developer console credits.",
            starterModels = listOf(
                DiscoveredModel("grok-2-latest", "Grok 2 Latest", 131_072),
                DiscoveredModel("grok-2-vision-latest", "Grok 2 Vision", 32_768)
            )
        ),
        AiProviderType.GROQ to ProviderUiSpec(
            provider = AiProviderType.GROQ,
            shortName = "Groq",
            tagline = "Ultra-Fast LPU Inference",
            badge = "FAST",
            icon = Icons.Rounded.Bolt,
            accent = EmeraldSuccess,
            consoleUrl = "https://console.groq.com/keys",
            keyFormatHint = "gsk_...",
            setupSteps = listOf(
                "Sign in to GroqCloud at console.groq.com.",
                "Navigate to API Keys (console.groq.com/keys).",
                "Click 'Create API Key', enter a label, and submit.",
                "Copy the gsk_... key right away.",
                "Paste below and tap Fetch All Models to load Llama, Qwen, and Gemma LPU models."
            ),
            billingNote = "Includes a fast free tier with per-minute token caps; Developer tier removes free limits.",
            starterModels = listOf(
                DiscoveredModel("llama-3.3-70b-versatile", "Llama 3.3 70B Versatile", 128_000),
                DiscoveredModel("llama-3.1-8b-instant", "Llama 3.1 8B Instant", 128_000),
                DiscoveredModel("qwen-qwq-32b", "Qwen QwQ 32B", 131_072)
            )
        ),
        AiProviderType.OPENROUTER to ProviderUiSpec(
            provider = AiProviderType.OPENROUTER,
            shortName = "OpenRouter",
            tagline = "All 300+ Models One Key",
            badge = "MULTI",
            icon = Icons.Rounded.Hub,
            accent = IndigoSpark,
            consoleUrl = "https://openrouter.ai/keys",
            keyFormatHint = "sk-or-v1-...",
            setupSteps = listOf(
                "Sign in at openrouter.ai using Google, GitHub, or email.",
                "Open Keys (openrouter.ai/keys) and click 'Create Key'.",
                "Optional: set a credit limit on the key and copy the sk-or-v1-... token.",
                "Free ':free' models work immediately without payment; add credits for premium models.",
                "Paste the key below and tap Fetch All Models to load all 300+ OpenRouter models."
            ),
            billingNote = "Accesses free models immediately and paid models across every lab from one balance.",
            starterModels = listOf(
                DiscoveredModel("anthropic/claude-3.5-sonnet", "Claude 3.5 Sonnet (OpenRouter)", 200_000),
                DiscoveredModel("openai/gpt-4o", "GPT-4o (OpenRouter)", 128_000),
                DiscoveredModel("google/gemini-2.5-flash", "Gemini 2.5 Flash (OpenRouter)", 1_000_000),
                DiscoveredModel("deepseek/deepseek-r1:free", "DeepSeek R1 Free", 64_000)
            )
        )
    )

    fun specFor(provider: AiProviderType): ProviderUiSpec =
        specs[provider] ?: ProviderUiSpec(
            provider = provider,
            shortName = provider.displayName,
            tagline = "AI Provider",
            badge = "AI",
            icon = Icons.Rounded.RocketLaunch,
            accent = ElectricCyan,
            consoleUrl = "https://aistudio.google.com/",
            keyFormatHint = "API Key",
            setupSteps = listOf("Obtain an API key from your provider console and paste it below."),
            billingNote = "Refer to provider documentation.",
            starterModels = listOf(DiscoveredModel(provider.defaultModel, provider.defaultModel))
        )
}
