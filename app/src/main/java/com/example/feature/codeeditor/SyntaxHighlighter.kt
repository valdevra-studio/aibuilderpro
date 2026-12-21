package com.example.feature.codeeditor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.example.core.storage.IndexedSymbol
import com.example.ui.theme.SyntaxPalette

enum class CodeLanguage(val label: String) {
    KOTLIN("Kotlin"),
    JAVA("Java"),
    TYPESCRIPT("TypeScript"),
    JAVASCRIPT("JavaScript"),
    PYTHON("Python"),
    HTML("HTML"),
    CSS("CSS"),
    JSON("JSON"),
    XML("XML"),
    YAML("YAML"),
    MARKDOWN("Markdown"),
    RUST("Rust"),
    GO("Go"),
    DART("Dart"),
    PHP("PHP"),
    CSHARP("C#"),
    CPP("C++"),
    SWIFT("Swift"),
    PLAIN("Text");

    companion object {
        fun detect(path: String): CodeLanguage {
            return when (path.substringAfterLast('.', "").lowercase()) {
                "kt", "kts", "gradle" -> KOTLIN
                "java" -> JAVA
                "ts", "tsx" -> TYPESCRIPT
                "js", "jsx", "mjs", "cjs" -> JAVASCRIPT
                "py" -> PYTHON
                "html", "htm" -> HTML
                "css", "scss" -> CSS
                "json" -> JSON
                "xml" -> XML
                "yml", "yaml" -> YAML
                "md" -> MARKDOWN
                "rs" -> RUST
                "go" -> GO
                "dart" -> DART
                "php" -> PHP
                "cs" -> CSHARP
                "c", "cpp", "cc", "h", "hpp" -> CPP
                "swift" -> SWIFT
                else -> PLAIN
            }
        }
    }
}

object CodeSyntaxEngine {

    private val kotlinKeywords = setOf(
        "package", "import", "class", "interface", "object", "data", "sealed", "enum",
        "fun", "suspend", "val", "var", "const", "private", "public", "internal", "protected",
        "override", "open", "abstract", "companion", "if", "else", "when", "for", "while",
        "return", "throw", "try", "catch", "finally", "true", "false", "null", "is", "in", "as",
        "by", "lazy", "remember", "LaunchedEffect", "Composable"
    )

    private val jsTsKeywords = setOf(
        "import", "export", "from", "default", "const", "let", "var", "function", "async",
        "await", "return", "if", "else", "switch", "case", "for", "while", "try", "catch",
        "interface", "type", "class", "extends", "implements", "new", "true", "false", "null", "undefined"
    )

    private val pythonKeywords = setOf(
        "import", "from", "as", "def", "async", "await", "class", "return", "if", "elif", "else",
        "for", "while", "try", "except", "finally", "with", "yield", "pass", "raise",
        "True", "False", "None", "and", "or", "not", "in", "is"
    )

    private val generalKeywords = setOf(
        "fn", "pub", "struct", "impl", "use", "mod", "let", "mut", "match", "func", "package",
        "defer", "go", "chan", "select", "void", "public", "static", "final", "extends", "implements",
        "namespace", "using", "async", "await", "function", "echo", "return", "guard", "protocol"
    )

    private val tokenRegex = Regex(
        """(//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|@[A-Za-z_][A-Za-z0-9_]*|\b\d+(?:\.\d+)?\b|\b[A-Za-z_][A-Za-z0-9_]*\b)"""
    )

    fun highlight(code: String, language: CodeLanguage, palette: SyntaxPalette): AnnotatedString {
        // Guard very large files so low-end devices stay responsive
        if (code.length > 45_000) {
            return AnnotatedString(code)
        }
        val kwSet = when (language) {
            CodeLanguage.KOTLIN, CodeLanguage.JAVA -> kotlinKeywords
            CodeLanguage.TYPESCRIPT, CodeLanguage.JAVASCRIPT -> jsTsKeywords
            CodeLanguage.PYTHON -> pythonKeywords
            else -> kotlinKeywords + jsTsKeywords + pythonKeywords + generalKeywords
        }

        return buildAnnotatedString {
            append(code)
            addStyle(SpanStyle(color = palette.plainText), 0, code.length)

            for (match in tokenRegex.findAll(code)) {
                val token = match.value
                val start = match.range.first
                val end = match.range.last + 1
                val style = when {
                    token.startsWith("//") || token.startsWith("/*") ||
                        (token.startsWith("#") && language in setOf(CodeLanguage.PYTHON, CodeLanguage.YAML, CodeLanguage.MARKDOWN, CodeLanguage.PHP)) ->
                        SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic)
                    token.startsWith("\"") || token.startsWith("'") ->
                        SpanStyle(color = palette.string)
                    token.startsWith("@") ->
                        SpanStyle(color = palette.annotation)
                    token.first().isDigit() ->
                        SpanStyle(color = palette.number)
                    token in kwSet ->
                        SpanStyle(color = palette.keyword, fontWeight = FontWeight.SemiBold)
                    token.first().isUpperCase() ->
                        SpanStyle(color = palette.type)
                    else -> null
                }
                if (style != null) {
                    addStyle(style, start, end)
                }
            }
        }
    }

    /**
     * Non-AI deterministic autocomplete using language keywords, framework APIs,
     * local buffer identifiers, and indexed project symbols.
     */
    fun suggestCompletions(
        prefix: String,
        language: CodeLanguage,
        currentBuffer: String,
        projectSymbols: List<IndexedSymbol>
    ): List<String> {
        if (prefix.length < 2) return emptyList()
        val lower = prefix.lowercase()

        val frameworkApis = when (language) {
            CodeLanguage.KOTLIN -> listOf(
                "Column", "Row", "Box", "Scaffold", "LazyColumn", "Surface", "Text", "Button",
                "OutlinedTextField", "Modifier", "StateFlow", "MutableStateFlow", "viewModelScope",
                "collectAsStateWithLifecycle", "remember", "LaunchedEffect", "suspend", "ViewModel"
            )
            CodeLanguage.TYPESCRIPT, CodeLanguage.JAVASCRIPT -> listOf(
                "useState", "useEffect", "useMemo", "console.log", "fetch", "async", "await",
                "document.querySelector", "addEventListener", "export default"
            )
            CodeLanguage.PYTHON -> listOf(
                "FastAPI", "APIRouter", "BaseModel", "Depends", "HTTPException", "def ", "async def "
            )
            else -> emptyList()
        }

        val keywords = when (language) {
            CodeLanguage.KOTLIN, CodeLanguage.JAVA -> kotlinKeywords
            CodeLanguage.TYPESCRIPT, CodeLanguage.JAVASCRIPT -> jsTsKeywords
            CodeLanguage.PYTHON -> pythonKeywords
            else -> generalKeywords
        }

        val localIdentifiers = Regex("""\b[A-Za-z_][A-Za-z0-9_]{2,}\b""")
            .findAll(currentBuffer.take(15_000))
            .map { it.value }
            .distinct()
            .toList()

        val symbolNames = projectSymbols.map { it.name }

        return (symbolNames + frameworkApis + keywords + localIdentifiers)
            .distinct()
            .filter { it.lowercase().startsWith(lower) && it != prefix }
            .take(8)
    }

    fun formatCode(code: String, language: CodeLanguage): String {
        if (language == CodeLanguage.JSON) {
            val trimmed = code.trim()
            if (trimmed.isNotEmpty()) {
                val formattedJson = runCatching {
                    when {
                        trimmed.startsWith("{") -> org.json.JSONObject(trimmed).toString(2)
                        trimmed.startsWith("[") -> org.json.JSONArray(trimmed).toString(2)
                        else -> null
                    }
                }.getOrNull()
                if (formattedJson != null) return formattedJson
            }
        }
        if (language == CodeLanguage.PYTHON || language == CodeLanguage.YAML || language == CodeLanguage.MARKDOWN) {
            return code.lines().joinToString("\n") { it.trimEnd() }
        }
        if (language == CodeLanguage.XML || language == CodeLanguage.HTML) {
            return formatMarkup(code, isHtml = language == CodeLanguage.HTML)
        }
        var indent = 0
        var inBlockComment = false
        val out = mutableListOf<String>()
        for (rawLine in code.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                out.add("")
                continue
            }
            if (!inBlockComment && (trimmed.startsWith("}") || trimmed.startsWith("]") || trimmed.startsWith(")"))) {
                indent = (indent - 1).coerceAtLeast(0)
            }
            out.add("    ".repeat(indent) + trimmed)

            if (inBlockComment) {
                val closeIdx = trimmed.indexOf("*/")
                if (closeIdx >= 0) {
                    inBlockComment = false
                    val afterComment = stripInlineCommentsAndStrings(trimmed.substring(closeIdx + 2))
                    val net = afterComment.count { it == '{' } - afterComment.count { it == '}' }
                    indent = (indent + net).coerceAtLeast(0)
                }
                continue
            }

            if ("/*" in trimmed && "*/" !in trimmed.substringAfter("/*")) {
                inBlockComment = true
            }
            val codeOnly = stripInlineCommentsAndStrings(trimmed)
            val opens = codeOnly.count { it == '{' }
            val closes = codeOnly.count { it == '}' }
            val net = opens - closes
            if (net > 0) indent += net
            else if (net < 0 && !trimmed.startsWith("}")) indent = (indent + net).coerceAtLeast(0)
        }
        return out.joinToString("\n")
    }

    private fun stripInlineCommentsAndStrings(line: String): String =
        line.replace(Regex(""""(?:\\.|[^"\\])*""""), "")
            .replace(Regex("""'(?:\\.|[^'\\])*'"""), "")
            .replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .replace(Regex("""/\*.*$"""), "")
            .replace(Regex("""//.*$"""), "")

    private fun formatMarkup(code: String, isHtml: Boolean): String {
        val voidTags = if (isHtml) {
            setOf("meta", "link", "br", "hr", "img", "input", "source", "area", "base", "col", "embed", "param", "track", "wbr")
        } else emptySet()
        var indent = 0
        val out = mutableListOf<String>()
        val openTagRegex = Regex("""^<([A-Za-z][A-Za-z0-9_.:-]*)([^>]*)>$""")
        for (rawLine in code.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                out.add("")
                continue
            }
            if (trimmed.startsWith("</")) {
                indent = (indent - 1).coerceAtLeast(0)
            }
            out.add("  ".repeat(indent) + trimmed)
            val openMatch = openTagRegex.matchEntire(trimmed)
            if (openMatch != null) {
                val tagName = openMatch.groupValues[1].lowercase()
                val attrs = openMatch.groupValues[2].trimEnd()
                if (!attrs.endsWith("/") && tagName !in voidTags) {
                    indent++
                }
            }
        }
        return out.joinToString("\n")
    }
}
