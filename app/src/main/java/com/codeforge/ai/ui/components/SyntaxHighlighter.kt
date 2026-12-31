package com.codeforge.ai.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

object SyntaxHighlighter {

    private val keywordColor = Color(0xFFC084FC)
    private val stringColor = Color(0xFF34D399)
    private val commentColor = Color(0xFF64748B)
    private val numberColor = Color(0xFFFBBF24)
    private val tagColor = Color(0xFF38BDF8)
    private val annotationColor = Color(0xFFFB7185)

    private val keywordsByExt = mapOf(
        "kt" to setOf("package", "import", "class", "interface", "object", "fun", "val", "var", "if", "else", "when", "for", "while", "return", "true", "false", "null", "override", "private", "public", "internal", "suspend", "data", "sealed", "enum", "companion", "try", "catch", "finally", "throw", "in", "is", "as", "by"),
        "kts" to setOf("plugins", "android", "dependencies", "implementation", "val", "var", "id", "version", "apply", "false", "true"),
        "java" to setOf("package", "import", "public", "private", "protected", "class", "interface", "extends", "implements", "void", "int", "boolean", "String", "if", "else", "for", "while", "return", "new", "static", "final", "try", "catch", "null", "true", "false"),
        "js" to setOf("const", "let", "var", "function", "return", "if", "else", "for", "while", "class", "import", "export", "default", "async", "await", "try", "catch", "true", "false", "null", "undefined"),
        "py" to setOf("def", "class", "import", "from", "as", "if", "elif", "else", "for", "while", "return", "True", "False", "None", "try", "except", "finally", "with", "yield", "lambda", "pass", "in", "not", "and", "or"),
        "css" to setOf("body", "display", "color", "background", "margin", "padding", "border", "font-family", "flex", "grid", "position", "width", "height"),
        "json" to setOf("true", "false", "null")
    )

    fun visualTransformationFor(fileName: String): VisualTransformation {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return VisualTransformation { text ->
            TransformedText(highlight(text.text, ext), OffsetMapping.Identity)
        }
    }

    fun highlight(code: String, ext: String): AnnotatedString {
        return buildAnnotatedString {
            append(code)

            // Comments
            val commentRegex = if (ext == "py" || ext == "yml" || ext == "yaml") {
                Regex("#[^\\n]*")
            } else if (ext == "html" || ext == "xml") {
                Regex("<!--[\\s\\S]*?-->")
            } else {
                Regex("//[^\\n]*|/\\*[\\s\\S]*?\\*/")
            }
            commentRegex.findAll(code).forEach {
                addStyle(SpanStyle(color = commentColor), it.range.first, it.range.last + 1)
            }

            // Strings
            val stringRegex = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'")
            stringRegex.findAll(code).forEach {
                addStyle(SpanStyle(color = stringColor), it.range.first, it.range.last + 1)
            }

            // Numbers
            val numberRegex = Regex("\\b\\d+(\\.\\d+)?\\b")
            numberRegex.findAll(code).forEach {
                addStyle(SpanStyle(color = numberColor), it.range.first, it.range.last + 1)
            }

            // Annotations
            if (ext == "kt" || ext == "java") {
                Regex("@[A-Za-z_][A-Za-z0-9_]*").findAll(code).forEach {
                    addStyle(SpanStyle(color = annotationColor), it.range.first, it.range.last + 1)
                }
            }

            // XML / HTML tags
            if (ext == "xml" || ext == "html") {
                Regex("</?[A-Za-z0-9_:-]+").findAll(code).forEach {
                    addStyle(SpanStyle(color = tagColor, fontWeight = FontWeight.SemiBold), it.range.first, it.range.last + 1)
                }
            }

            // Keywords
            val keywords = keywordsByExt[ext] ?: emptySet()
            if (keywords.isNotEmpty()) {
                val wordRegex = Regex("\\b[A-Za-z_][A-Za-z0-9_]*\\b")
                wordRegex.findAll(code).forEach { match ->
                    if (match.value in keywords) {
                        addStyle(
                            SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold),
                            match.range.first,
                            match.range.last + 1
                        )
                    }
                }
            }
        }
    }

    fun formatCode(code: String, fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "py") {
            return code.lines().joinToString("\n") { it.trimEnd() }
        }
        var indent = 0
        val out = mutableListOf<String>()
        for (rawLine in code.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("}") || trimmed.startsWith(")") || trimmed.startsWith("]") || trimmed.startsWith("</")) {
                indent = (indent - 1).coerceAtLeast(0)
            }
            val prefix = "    ".repeat(indent)
            out.add(if (trimmed.isEmpty()) "" else prefix + trimmed)
            if (trimmed.endsWith("{") || trimmed.endsWith("(") || (trimmed.startsWith("<") && !trimmed.startsWith("</") && !trimmed.endsWith("/>") && !trimmed.contains("</"))) {
                indent++
            }
        }
        return out.joinToString("\n")
    }
}
