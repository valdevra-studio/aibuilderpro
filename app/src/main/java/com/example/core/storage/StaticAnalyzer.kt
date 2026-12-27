package com.example.core.storage

import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class StaticAnalyzer(private val storage: WorkspaceStorage) {

    private val secretRegexes = listOf(
        Regex("""sk-[A-Za-z0-9]{20,}""") to "Potential hardcoded OpenAI/Anthropic secret key",
        Regex("""sk_live_[0-9A-Za-z]{20,}""") to "Potential hardcoded Stripe live secret key",
        Regex("""AIza[0-9A-Za-z\-_]{30,}""") to "Potential hardcoded Google API key",
        Regex("""ghp_[A-Za-z0-9]{20,}""") to "Potential hardcoded GitHub personal access token",
        Regex("""xox[baprs]-[0-9A-Za-z-]{10,}""") to "Potential hardcoded Slack API token",
        Regex("""AKIA[0-9A-Z]{16}""") to "Potential hardcoded AWS access key",
        Regex("""-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----""") to "Embedded private key block"
    )

    private val sqlInterpolationRegex = Regex(
        """(?:["'`]|f["'])\s*(?:SELECT\b|INSERT\s+INTO\b|UPDATE\b\s+\w+\s+SET\b|DELETE\s+FROM\b)[^"'`\n]{0,120}(?:\$\{|\{\s*[A-Za-z_][A-Za-z0-9_.]*\s*\})""",
        RegexOption.IGNORE_CASE
    )

    private val unsafeExecRegex = Regex(
        """\b(?:eval\s*\(|exec\s*\(|subprocess\.[A-Za-z_]+\([^)\n]*shell\s*=\s*True)"""
    )
    private val bareExceptRegex = Regex("""^\s*except\s*:""")

    private val emptyCatchRegex = Regex("""catch\s*\([^)]*\)\s*\{\s*\}""")

    suspend fun analyzeProject(projectId: String): List<BuildDiagnostic> =
        withContext(Dispatchers.IO) {
            val root = storage.getProjectDir(projectId)
            if (!root.isDirectory) return@withContext emptyList()
            val ignorePatterns = storage.readGitIgnorePatterns(projectId)
            val diagnostics = mutableListOf<BuildDiagnostic>()

            try {
                if (!root.isDirectory) return@withContext emptyList()
                root.walkTopDown()
                    .filter {
                        it.isFile &&
                            !it.path.contains(".aibuilder_") &&
                            it.length() < 500_000L &&
                            !storage.isIgnoredPath(it.relativeTo(root).path.replace(File.separatorChar, '/'), ignorePatterns)
                    }
                    .forEach { file ->
                        val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                        val content = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEach
                        diagnostics.addAll(analyzeFileContent(rel, content))
                    }
            } catch (_: AssertionError) {
                // Project directory was removed concurrently while scanning.
                return@withContext emptyList()
            }
            diagnostics
        }

    fun analyzeFileContent(relativePath: String, content: String): List<BuildDiagnostic> {
        val list = mutableListOf<BuildDiagnostic>()
        val ext = relativePath.substringAfterLast('.', "").lowercase()

        // 1. Secret leak scan, TODO/FIXME markers, and empty catch check
        content.lines().forEachIndexed { idx, line ->
            for ((regex, msg) in secretRegexes) {
                if (regex.containsMatchIn(line)) {
                    list.add(
                        BuildDiagnostic(
                            filePath = relativePath,
                            line = idx + 1,
                            severity = DiagnosticSeverity.ERROR,
                            message = "$msg detected — move to Keystore or environment variables.",
                            rule = "security-secret-scan"
                        )
                    )
                }
            }
            if ("TODO" in line || "FIXME" in line) {
                list.add(
                    BuildDiagnostic(
                        filePath = relativePath,
                        line = idx + 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Unresolved marker: ${line.trim().take(72)}",
                        rule = "todo-marker"
                    )
                )
            }
            if ((ext == "kt" || ext == "kts") && "GlobalScope." in line) {
                list.add(
                    BuildDiagnostic(
                        filePath = relativePath,
                        line = idx + 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Avoid GlobalScope in Kotlin; prefer structured coroutine scopes (viewModelScope/lifecycleScope).",
                        rule = "kotlin-global-scope"
                    )
                )
            }
            if (ext in setOf("kt", "java", "ts", "tsx", "js", "jsx", "py", "php", "cs", "go") &&
                sqlInterpolationRegex.containsMatchIn(line)
            ) {
                list.add(
                    BuildDiagnostic(
                        filePath = relativePath,
                        line = idx + 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Potential SQL string interpolation detected; use parameterized queries instead.",
                        rule = "sql-injection-risk"
                    )
                )
            }
            if (ext == "py" && bareExceptRegex.containsMatchIn(line)) {
                list.add(
                    BuildDiagnostic(
                        filePath = relativePath,
                        line = idx + 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Avoid bare 'except:' in Python; catch a specific Exception type.",
                        rule = "python-bare-except"
                    )
                )
            }
            if (ext in setOf("py", "js", "mjs", "cjs", "ts", "tsx", "jsx", "php") &&
                unsafeExecRegex.containsMatchIn(line)
            ) {
                list.add(
                    BuildDiagnostic(
                        filePath = relativePath,
                        line = idx + 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Dynamic eval/exec or shell=True call detected — validate and sanitize all inputs.",
                        rule = "security-unsafe-exec"
                    )
                )
            }
        }

        emptyCatchRegex.findAll(content).forEach { match ->
            val lineNum = content.substring(0, match.range.first).count { it == '\n' } + 1
            list.add(
                BuildDiagnostic(
                    filePath = relativePath,
                    line = lineNum,
                    severity = DiagnosticSeverity.WARNING,
                    message = "Empty catch block swallows exceptions silently.",
                    rule = "empty-catch"
                )
            )
        }

        // 2. JSON validation
        if (ext == "json") {
            val trimmed = content.trim()
            if (trimmed.isNotEmpty()) {
                runCatching {
                    if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
                }.onFailure { err ->
                    list.add(
                        BuildDiagnostic(
                            filePath = relativePath,
                            line = 1,
                            severity = DiagnosticSeverity.ERROR,
                            message = "Invalid JSON: ${err.message}",
                            rule = "json-syntax"
                        )
                    )
                }
            }
        }

        // 3. Brace/paren/bracket balance for code files
        if (ext in setOf("kt", "kts", "java", "py", "js", "mjs", "cjs", "jsx", "ts", "tsx", "css", "scss", "rs", "go", "dart", "c", "cpp", "h", "hpp", "cs", "swift", "php")) {
            checkDelimiterBalance(relativePath, ext, content, list)
        }

        // 4. XML & HTML tag structure check
        if (ext == "xml" || ext == "html" || ext == "htm") {
            if (content.isNotBlank() && !content.trimStart().startsWith("<")) {
                list.add(
                    BuildDiagnostic(
                        filePath = relativePath,
                        line = 1,
                        severity = DiagnosticSeverity.ERROR,
                        message = "${ext.uppercase()} file must start with a valid tag or declaration.",
                        rule = "markup-syntax"
                    )
                )
            } else if (ext == "xml") {
                checkXmlBalance(relativePath, content, list)
            } else {
                checkHtmlBalance(relativePath, content, list)
            }
        }

        // 5. Python tab/space mix check
        if (ext == "py") {
            var hasTabIndent = false
            var hasSpaceIndent = false
            content.lines().forEachIndexed { idx, line ->
                if (line.startsWith("\t")) hasTabIndent = true
                if (line.startsWith("    ")) hasSpaceIndent = true
                if (hasTabIndent && hasSpaceIndent) {
                    list.add(
                        BuildDiagnostic(
                            filePath = relativePath,
                            line = idx + 1,
                            severity = DiagnosticSeverity.WARNING,
                            message = "Mixed tabs and spaces in Python indentation.",
                            rule = "python-indent"
                        )
                    )
                    return@forEachIndexed
                }
            }
        }

        return list
    }

    private fun checkXmlBalance(relativePath: String, content: String, out: MutableList<BuildDiagnostic>) {
        val cleaned = content
            .replace(Regex("""<!--[\s\S]*?-->"""), "")
            .replace(Regex("""<\?[\s\S]*?\?>"""), "")
            .replace(Regex("""<!DOCTYPE[\s\S]*?>""", RegexOption.IGNORE_CASE), "")
        val tagRegex = Regex("""<(/?)([A-Za-z_][A-Za-z0-9_.:-]*)([^>]*)>""")
        val stack = ArrayDeque<Pair<String, Int>>()
        for (match in tagRegex.findAll(cleaned)) {
            val isClosing = match.groupValues[1] == "/"
            val tagName = match.groupValues[2]
            val attrs = match.groupValues[3]
            val isSelfClosing = attrs.trimEnd().endsWith("/")
            val lineNum = cleaned.substring(0, match.range.first).count { it == '\n' } + 1
            if (isSelfClosing) continue
            if (!isClosing) {
                stack.addLast(tagName to lineNum)
            } else {
                if (stack.isEmpty() || stack.last().first != tagName) {
                    out.add(
                        BuildDiagnostic(
                            filePath = relativePath,
                            line = lineNum,
                            severity = DiagnosticSeverity.ERROR,
                            message = "Mismatched closing XML tag </$tagName>",
                            rule = "xml-balance"
                        )
                    )
                    return
                }
                stack.removeLast()
            }
        }
        if (stack.isNotEmpty()) {
            val (unclosed, lineNum) = stack.last()
            out.add(
                BuildDiagnostic(
                    filePath = relativePath,
                    line = lineNum,
                    severity = DiagnosticSeverity.ERROR,
                    message = "Unclosed XML tag <$unclosed>",
                    rule = "xml-balance"
                )
            )
        }
    }

    private fun checkHtmlBalance(relativePath: String, content: String, out: MutableList<BuildDiagnostic>) {
        val voidTags = setOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
        )
        val cleaned = content
            .replace(Regex("""<!--[\s\S]*?-->"""), "")
            .replace(Regex("""<!DOCTYPE[\s\S]*?>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<script\b[\s\S]*?</script>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<style\b[\s\S]*?</style>""", RegexOption.IGNORE_CASE), "")
        val tagRegex = Regex("""<(/?)([A-Za-z][A-Za-z0-9-]*)([^>]*)>""")
        val stack = ArrayDeque<Pair<String, Int>>()
        for (match in tagRegex.findAll(cleaned)) {
            val isClosing = match.groupValues[1] == "/"
            val tagName = match.groupValues[2].lowercase()
            val attrs = match.groupValues[3]
            if (tagName in voidTags || attrs.trimEnd().endsWith("/")) continue
            val lineNum = cleaned.substring(0, match.range.first).count { it == '\n' } + 1
            if (!isClosing) {
                stack.addLast(tagName to lineNum)
            } else {
                if (stack.isEmpty() || stack.last().first != tagName) {
                    out.add(
                        BuildDiagnostic(
                            filePath = relativePath,
                            line = lineNum,
                            severity = DiagnosticSeverity.WARNING,
                            message = "Mismatched closing HTML tag </$tagName>",
                            rule = "html-tag-balance"
                        )
                    )
                    return
                }
                stack.removeLast()
            }
        }
        if (stack.isNotEmpty()) {
            val (unclosed, lineNum) = stack.last()
            out.add(
                BuildDiagnostic(
                    filePath = relativePath,
                    line = lineNum,
                    severity = DiagnosticSeverity.WARNING,
                    message = "Unclosed HTML tag <$unclosed>",
                    rule = "html-tag-balance"
                )
            )
        }
    }

    private fun checkDelimiterBalance(
        relativePath: String,
        ext: String,
        content: String,
        out: MutableList<BuildDiagnostic>
    ) {
        var braceBalance = 0
        var parenBalance = 0
        var bracketBalance = 0
        var inString: Char? = null
        var inTemplate = false
        val templateReturnBraces = ArrayDeque<Int>()
        var escaped = false
        var lineNum = 1

        val supportsTripleQuote = ext in setOf("kt", "kts", "dart", "py")
        val supportsHashComment = ext == "py"
        val supportsJsTemplate = ext in setOf("js", "mjs", "cjs", "jsx", "ts", "tsx")
        val supportsGoRawString = ext == "go"
        val isRust = ext == "rs"
        val isJsx = ext in setOf("jsx", "tsx")
        val allowsMultilineQuotes = ext in setOf("dart", "php")

        var i = 0
        while (i < content.length) {
            val c = content[i]

            if (inTemplate) {
                if (c == '\n') lineNum++
                if (escaped) {
                    escaped = false
                    i++
                    continue
                }
                if (c == '\\') {
                    escaped = true
                    i++
                    continue
                }
                if (c == '$' && i + 1 < content.length && content[i + 1] == '{') {
                    templateReturnBraces.addLast(braceBalance)
                    braceBalance++
                    inTemplate = false
                    i += 2
                    continue
                }
                if (c == '`') {
                    inTemplate = false
                    i++
                    continue
                }
                i++
                continue
            }

            if (inString != null) {
                if (c == '\n') {
                    lineNum++
                    if (!allowsMultilineQuotes && !escaped) {
                        inString = null
                    }
                    escaped = false
                    i++
                    continue
                }
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == inString) {
                    inString = null
                }
                i++
                continue
            }

            if (c == '\n') {
                lineNum++
                i++
                continue
            }

            // Line comments
            if (c == '/' && i + 1 < content.length && content[i + 1] == '/') {
                while (i < content.length && content[i] != '\n') i++
                continue
            }
            // Block comments
            if (c == '/' && i + 1 < content.length && content[i + 1] == '*') {
                i += 2
                while (i + 1 < content.length && !(content[i] == '*' && content[i + 1] == '/')) {
                    if (content[i] == '\n') lineNum++
                    i++
                }
                i += 2
                continue
            }
            // Hash comments in Python
            if (supportsHashComment && c == '#') {
                while (i < content.length && content[i] != '\n') i++
                continue
            }
            // Triple-quoted raw strings in Kotlin / Dart / Python
            if (supportsTripleQuote && content.startsWith("\"\"\"", i)) {
                i += 3
                while (i < content.length && !content.startsWith("\"\"\"", i)) {
                    if (content[i] == '\n') lineNum++
                    i++
                }
                if (i < content.length) i += 3
                continue
            }
            // Triple-single-quoted strings in Dart / Python
            if ((ext == "dart" || ext == "py") && content.startsWith("'''", i)) {
                i += 3
                while (i < content.length && !content.startsWith("'''", i)) {
                    if (content[i] == '\n') lineNum++
                    i++
                }
                if (i < content.length) i += 3
                continue
            }
            // Go raw string literals (`...`)
            if (supportsGoRawString && c == '`') {
                i++
                while (i < content.length && content[i] != '`') {
                    if (content[i] == '\n') lineNum++
                    i++
                }
                if (i < content.length) i++
                continue
            }
            // JS/TS template literals (`...${...}...`)
            if (supportsJsTemplate && c == '`') {
                inTemplate = true
                i++
                continue
            }

            when (c) {
                '"' -> inString = '"'
                '\'' -> {
                    val isRustLifetime = isRust && !isRustCharLiteral(content, i)
                    val isJsxContraction = isJsx && i > 0 && content[i - 1].isLetter()
                    if (!isRustLifetime && !isJsxContraction) {
                        inString = '\''
                    }
                }
                '{' -> braceBalance++
                '}' -> {
                    braceBalance--
                    if (braceBalance < 0) {
                        out.add(
                            BuildDiagnostic(
                                filePath = relativePath,
                                line = lineNum,
                                severity = DiagnosticSeverity.ERROR,
                                message = "Unexpected closing brace '}'",
                                rule = "brace-balance"
                            )
                        )
                        return
                    }
                    if (templateReturnBraces.isNotEmpty() && braceBalance == templateReturnBraces.last()) {
                        templateReturnBraces.removeLast()
                        inTemplate = true
                    }
                }
                '(' -> parenBalance++
                ')' -> {
                    parenBalance--
                    if (parenBalance < 0) {
                        out.add(
                            BuildDiagnostic(
                                filePath = relativePath,
                                line = lineNum,
                                severity = DiagnosticSeverity.ERROR,
                                message = "Unexpected closing parenthesis ')'",
                                rule = "paren-balance"
                            )
                        )
                        return
                    }
                }
                '[' -> bracketBalance++
                ']' -> {
                    bracketBalance--
                    if (bracketBalance < 0) {
                        out.add(
                            BuildDiagnostic(
                                filePath = relativePath,
                                line = lineNum,
                                severity = DiagnosticSeverity.ERROR,
                                message = "Unexpected closing bracket ']'",
                                rule = "bracket-balance"
                            )
                        )
                        return
                    }
                }
            }
            i++
        }

        if (braceBalance > 0) {
            out.add(
                BuildDiagnostic(
                    filePath = relativePath,
                    line = lineNum,
                    severity = DiagnosticSeverity.ERROR,
                    message = "Unclosed '{' ($braceBalance missing '}')",
                    rule = "brace-balance"
                )
            )
        }
        if (parenBalance > 0) {
            out.add(
                BuildDiagnostic(
                    filePath = relativePath,
                    line = lineNum,
                    severity = DiagnosticSeverity.ERROR,
                    message = "Unclosed '(' ($parenBalance missing ')')",
                    rule = "paren-balance"
                )
            )
        }
        if (bracketBalance > 0) {
            out.add(
                BuildDiagnostic(
                    filePath = relativePath,
                    line = lineNum,
                    severity = DiagnosticSeverity.ERROR,
                    message = "Unclosed '[' ($bracketBalance missing ']')",
                    rule = "bracket-balance"
                )
            )
        }
    }

    private fun isRustCharLiteral(content: String, index: Int): Boolean {
        if (index + 1 >= content.length) return false
        val next = content[index + 1]
        if (next == '\\') return true
        // Single character literal like 'a' or '0'
        if (next != '\'' && next != '\n' && index + 2 < content.length && content[index + 2] == '\'') {
            return true
        }
        return false
    }
}
