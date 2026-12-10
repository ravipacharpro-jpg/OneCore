package ai.onecore.core.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val HEADING_REGEX = Regex("^(#{1,6})\\s+(.+)$")
private val BULLET_REGEX = Regex("^(\\s*)([-*+])\\s+(.+)$")
private val NUM_REGEX = Regex("^(\\s*)(\\d+\\.)\\s+(.+)$")
private val ANY_LIST_REGEX = Regex("^\\s*(?:[-*+]|\\d+\\.)\\s+.+$")
private val TASK_REGEX = Regex("^\\[( |x|X)]\\s+(.+)$")
private val SUMMARY_REGEX = Regex("<summary[^>]*>(.*?)</summary>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val DETAILS_OPEN_REGEX = Regex("<details[^>]*>", RegexOption.IGNORE_CASE)
private val FILE_PATH_REGEX = Regex("(?<![\\w./])(?:~?/)(?:[\\w.@+-]+/)+[\\w.@+-]+\\.[A-Za-z0-9]+")
private val SIMPLE_INLINE_REGEX = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`")
private val RICH_INLINE_REGEX = Regex(
    "\\*\\*\\*(.+?)\\*\\*\\*|" +
        "\\*\\*(.+?)\\*\\*|" +
        "__(.+?)__|" +
        "~~(.+?)~~|" +
        "`([^`]+)`|" +
        "\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|" +
        "(?<![\\w*])\\*([^\\s*][^*]*?[^\\s*]|[^\\s*])\\*(?![\\w*])|" +
        "(?<![\\w])_([^_]+)_(?![\\w])",
)

sealed interface MarkdownBlock {
    data class TextBlock(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
}

fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    if (!raw.contains("```")) return listOf(MarkdownBlock.TextBlock(raw))
    val out = mutableListOf<MarkdownBlock>()
    val lines = raw.lines()
    val buf = StringBuilder()
    var inCode = false
    var lang = ""

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                if (buf.isNotBlank()) out.add(MarkdownBlock.TextBlock(buf.toString().trimEnd()))
                buf.setLength(0)
                lang = trimmed.removePrefix("```").trim()
                inCode = true
            } else {
                out.add(MarkdownBlock.CodeBlock(lang, buf.toString().trimEnd()))
                buf.setLength(0)
                lang = ""
                inCode = false
            }
        } else {
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)
        }
    }
    if (buf.isNotEmpty()) {
        if (inCode) out.add(MarkdownBlock.CodeBlock(lang, buf.toString().trimEnd()))
        else out.add(MarkdownBlock.TextBlock(buf.toString().trimEnd()))
    }
    return out
}

@Composable
fun OneCoreMarkdownText(
    markdown: String,
    textColor: Color,
    modifier: Modifier = Modifier,
    richOpenCodeMode: Boolean = false,
) {
    val context = LocalContext.current
    val onFileClick: (String) -> Unit = remember(context) {
        { path ->
            runCatching {
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cb?.setPrimaryClip(ClipData.newPlainText("File path", path))
            }
            android.widget.Toast.makeText(context, "Path copied", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.TextBlock -> {
                    if (!richOpenCodeMode) {
                        val annotated = remember(block.text, textColor, onFileClick) {
                            formatInlineMarkdown(block.text, textColor, rich = false, onFileClick = onFileClick)
                        }
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                        )
                    } else {
                        OpenCodeRichTextBlock(text = block.text, textColor = textColor, onFileClick = onFileClick)
                    }
                }
                is MarkdownBlock.CodeBlock -> {
                    CodeSnippetCard(language = block.language, code = block.code)
                }
            }
        }
    }
}

@Composable
private fun OpenCodeRichTextBlock(
    text: String,
    textColor: Color,
    onFileClick: ((String) -> Unit)? = null,
) {
    val lines = remember(text) { text.lines() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var idx = 0
        while (idx < lines.size) {
            val line = lines[idx]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                idx++
                continue
            }
            // Collapsible HTML <details><summary>…</summary>…</details>
            if (trimmed.startsWith("<details", ignoreCase = true)) {
                val blockLines = mutableListOf<String>()
                var depth = 0
                while (idx < lines.size) {
                    val current = lines[idx]
                    blockLines.add(current)
                    val lower = current.lowercase()
                    if (lower.contains("<details")) depth++
                    if (lower.contains("</details>")) {
                        depth--
                        if (depth <= 0) {
                            idx++
                            break
                        }
                    }
                    idx++
                }
                val raw = blockLines.joinToString("\n")
                val summary = SUMMARY_REGEX.find(raw)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "Details" }
                val body = raw
                    .replace(SUMMARY_REGEX, "")
                    .replace(DETAILS_OPEN_REGEX, "")
                    .replace("</details>", "", ignoreCase = true)
                    .trim()
                DetailsBlockCard(summary = summary, body = body, textColor = textColor)
                continue
            }
            // Horizontal rule
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                idx++
                continue
            }
            // Headings (# to ######)
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val content = headingMatch.groupValues[2]
                val style = when (level) {
                    1 -> MaterialTheme.typography.titleMedium
                    2 -> MaterialTheme.typography.titleSmall
                    3 -> MaterialTheme.typography.bodyLarge
                    else -> MaterialTheme.typography.bodyMedium
                }
                Text(
                    text = formatInlineMarkdown(content, textColor, rich = true, onFileClick = onFileClick),
                    style = style.copy(fontWeight = FontWeight.Bold),
                    color = textColor,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                )
                idx++
                continue
            }
            // Blockquote (> ...), supports nested levels (>> ...)
            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<Pair<Int, String>>()
                while (idx < lines.size) {
                    val quoteTrimmed = lines[idx].trim()
                    if (!quoteTrimmed.startsWith(">")) break
                    var depth = 0
                    var rest = quoteTrimmed
                    while (rest.startsWith(">")) {
                        depth++
                        rest = rest.removePrefix(">").trimStart()
                    }
                    quoteLines.add(depth.coerceAtLeast(1) to rest)
                    idx++
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OneCoreTokens.Colors.Mint.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                        .padding(vertical = 6.dp, horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    quoteLines.forEach { (depth, quoteText) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .padding(start = ((depth - 1) * 12).dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(OneCoreTokens.Colors.Mint, RoundedCornerShape(2.dp)),
                            )
                            Text(
                                text = formatInlineMarkdown(quoteText, textColor.copy(alpha = 0.9f), rich = true, onFileClick = onFileClick),
                                style = MaterialTheme.typography.bodyMedium,
                                color = textColor.copy(alpha = 0.9f),
                            )
                        }
                    }
                }
                continue
            }
            // Markdown Table (| col | col |)
            if (trimmed.startsWith("|") && trimmed.endsWith("|") && idx + 1 < lines.size &&
                lines[idx + 1].trim().let { it.startsWith("|") && it.contains("-") }
            ) {
                val tableRows = mutableListOf<List<String>>()
                while (idx < lines.size) {
                    val rowTrim = lines[idx].trim()
                    if (!rowTrim.startsWith("|") || !rowTrim.endsWith("|")) break
                    val cells = rowTrim.trim('|').split("|").map { it.trim() }
                    val isSeparator = cells.all { it.isNotEmpty() && it.all { ch -> ch == '-' || ch == ':' || ch == ' ' } }
                    if (!isSeparator) tableRows.add(cells)
                    idx++
                }
                if (tableRows.isNotEmpty()) {
                    val colCount = tableRows.maxOf { it.size }.coerceAtLeast(1)
                    val colWidths = List(colCount) { cIdx ->
                        val maxChars = tableRows.maxOf { row -> row.getOrNull(cIdx)?.length ?: 0 }
                        (maxChars * 7.2f + 22f).coerceIn(76f, 210f).dp
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF0D0F13),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    ) {
                        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            tableRows.forEachIndexed { rIdx, row ->
                                Row(
                                    modifier = Modifier
                                        .background(if (rIdx == 0) OneCoreTokens.Colors.Mint.copy(alpha = 0.12f) else Color.Transparent)
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                ) {
                                    for (cIdx in 0 until colCount) {
                                        val cell = row.getOrNull(cIdx).orEmpty()
                                        Text(
                                            text = formatInlineMarkdown(cell, textColor, rich = true, onFileClick = onFileClick),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = if (rIdx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                            ),
                                            color = textColor,
                                            modifier = Modifier
                                                .width(colWidths[cIdx])
                                                .padding(end = 10.dp),
                                        )
                                    }
                                }
                                if (rIdx < tableRows.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                }
                            }
                        }
                    }
                }
                continue
            }
            // Bullet list (- , * , + ) and GitHub task list (- [x] / - [ ])
            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                val indentLevel = (bulletMatch.groupValues[1].length / 2).coerceAtMost(3)
                val content = bulletMatch.groupValues[3]
                val taskMatch = TASK_REGEX.matchEntire(content.trim())
                if (taskMatch != null) {
                    val checked = taskMatch.groupValues[1].equals("x", ignoreCase = true)
                    val label = taskMatch.groupValues[2]
                    Row(
                        modifier = Modifier.padding(start = (indentLevel * 14).dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (checked) OneCoreTokens.Colors.Mint else Color.Transparent)
                                .border(
                                    BorderStroke(1.dp, if (checked) OneCoreTokens.Colors.Mint else OneCoreTokens.Colors.TextMutedDark),
                                    RoundedCornerShape(4.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (checked) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = Color(0xFF0D0F13),
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                        Text(
                            text = formatInlineMarkdown(label, textColor, rich = true, onFileClick = onFileClick),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (checked) textColor.copy(alpha = 0.6f) else textColor,
                            textDecoration = if (checked) TextDecoration.LineThrough else null,
                        )
                    }
                } else {
                    val dot = if (indentLevel == 0) "•" else "◦"
                    Row(
                        modifier = Modifier.padding(start = (indentLevel * 14).dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = dot,
                            style = MaterialTheme.typography.bodyMedium,
                            color = OneCoreTokens.Colors.Mint,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = formatInlineMarkdown(content, textColor, rich = true, onFileClick = onFileClick),
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                        )
                    }
                }
                idx++
                continue
            }
            // Numbered list (1. , 2. )
            val numMatch = NUM_REGEX.matchEntire(line)
            if (numMatch != null) {
                val indentLevel = (numMatch.groupValues[1].length / 2).coerceAtMost(3)
                val num = numMatch.groupValues[2]
                val content = numMatch.groupValues[3]
                Row(
                    modifier = Modifier.padding(start = (indentLevel * 14).dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = num,
                        style = MaterialTheme.typography.bodyMedium,
                        color = OneCoreTokens.Colors.Mint,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = formatInlineMarkdown(content, textColor, rich = true, onFileClick = onFileClick),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }
                idx++
                continue
            }
            // Regular paragraph line(s)
            val para = StringBuilder(line)
            idx++
            while (idx < lines.size) {
                val next = lines[idx]
                val nt = next.trim()
                if (nt.isEmpty() || nt == "---" || nt == "***" || nt == "___" ||
                    nt.startsWith("#") || nt.startsWith(">") || nt.startsWith("|") ||
                    nt.startsWith("<details", ignoreCase = true) ||
                    ANY_LIST_REGEX.matches(next)
                ) {
                    break
                }
                para.append('\n').append(next)
                idx++
            }
            Text(
                text = formatInlineMarkdown(para.toString(), textColor, rich = true, onFileClick = onFileClick),
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
        }
    }
}

private data class InlineToken(
    val start: Int,
    val end: Int,
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val linkUrl: String? = null,
    val filePath: String? = null,
)

private fun formatInlineMarkdown(
    text: String,
    baseColor: Color,
    rich: Boolean = false,
    onFileClick: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    val tokens = mutableListOf<InlineToken>()
    if (!rich) {
        for (m in SIMPLE_INLINE_REGEX.findAll(text)) {
            val boldGroup = m.groups[1]?.value ?: m.groups[2]?.value
            val codeGroup = m.groups[3]?.value
            when {
                boldGroup != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, boldGroup, bold = true))
                codeGroup != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, codeGroup, code = true))
            }
        }
    } else {
        for (m in RICH_INLINE_REGEX.findAll(text)) {
            val boldItalic = m.groups[1]?.value
            val bold = m.groups[2]?.value ?: m.groups[3]?.value
            val strike = m.groups[4]?.value
            val code = m.groups[5]?.value
            val linkText = m.groups[6]?.value
            val linkUrl = m.groups[7]?.value
            val italic = m.groups[8]?.value ?: m.groups[9]?.value
            when {
                boldItalic != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, boldItalic, bold = true, italic = true))
                bold != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, bold, bold = true))
                strike != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, strike, strike = true))
                code != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, code, code = true))
                linkText != null && linkUrl != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, linkText, linkUrl = linkUrl))
                italic != null -> tokens.add(InlineToken(m.range.first, m.range.last + 1, italic, italic = true))
            }
        }
    }
    // Clickable absolute file paths, without overlapping other inline tokens.
    if (onFileClick != null) {
        for (m in FILE_PATH_REGEX.findAll(text)) {
            val overlaps = tokens.any { m.range.first < it.end && m.range.last + 1 > it.start }
            if (!overlaps) tokens.add(InlineToken(m.range.first, m.range.last + 1, m.value, filePath = m.value))
        }
    }
    tokens.sortBy { it.start }
    var cursor = 0
    for (token in tokens) {
        if (token.start < cursor) continue
        if (token.start > cursor) append(text.substring(cursor, token.start))
        val style = SpanStyle(
            fontWeight = if (token.bold) FontWeight.SemiBold else null,
            fontStyle = if (token.italic) FontStyle.Italic else null,
            fontFamily = if (token.code) FontFamily.Monospace else null,
            textDecoration = when {
                token.strike -> TextDecoration.LineThrough
                token.linkUrl != null || token.filePath != null -> TextDecoration.Underline
                else -> null
            },
            color = when {
                token.code -> OneCoreTokens.Colors.Mint
                token.strike -> baseColor.copy(alpha = 0.65f)
                token.linkUrl != null || token.filePath != null -> OneCoreTokens.Colors.Mint
                else -> baseColor
            },
        )
        val url = token.linkUrl
        val path = token.filePath
        when {
            url != null -> {
                pushLink(LinkAnnotation.Url(url = url, styles = TextLinkStyles(style = style)))
                append(token.text)
                pop()
            }
            path != null && onFileClick != null -> {
                pushLink(
                    LinkAnnotation.Clickable(
                        tag = path,
                        styles = TextLinkStyles(style = style),
                        linkInteractionListener = LinkInteractionListener { onFileClick(path) },
                    ),
                )
                append(token.text)
                pop()
            }
            else -> {
                pushStyle(style)
                append(token.text)
                pop()
            }
        }
        cursor = token.end
    }
    if (cursor < text.length) append(text.substring(cursor))
}

@Composable
private fun DetailsBlockCard(summary: String, body: String, textColor: Color) {
    var expanded by remember(summary, body) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (expanded) "Hide" else "Show",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OneCoreMarkdownText(
                    markdown = body,
                    textColor = textColor,
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    richOpenCodeMode = true,
                )
            }
        }
    }
}

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "if", "else", "when", "for", "while", "return", "import", "package",
    "class", "object", "interface", "def", "function", "const", "let", "true", "false", "null",
    "nil", "do", "in", "is", "as", "try", "catch", "finally", "throw", "new", "public", "private",
    "protected", "static", "void", "int", "long", "float", "double", "bool", "boolean", "String",
    "from", "lambda", "elif", "then", "fi", "done", "echo", "print", "console", "export", "default",
    "async", "await",
)

/** Lightweight, dependency-free syntax highlighting for fenced code blocks. */
private fun highlightCode(code: String, language: String): AnnotatedString = buildAnnotatedString {
    val base = Color(0xFFE6EDF3)
    val lang = language.lowercase()
    if (lang == "diff" || lang == "patch") {
        val lines = code.lines()
        lines.forEachIndexed { index, line ->
            val color = when {
                line.startsWith("+++") || line.startsWith("---") -> Color(0xFF8B949E)
                line.startsWith("+") -> Color(0xFF7EE787)
                line.startsWith("-") -> Color(0xFFFF7B72)
                line.startsWith("@@") -> Color(0xFF79C0FF)
                line.startsWith("diff ") || line.startsWith("index ") -> Color(0xFF8B949E)
                else -> base
            }
            pushStyle(SpanStyle(color = color))
            append(line)
            pop()
            if (index < lines.lastIndex) append('\n')
        }
        return@buildAnnotatedString
    }
    val keywordPattern = Regex("\\b(?:" + CODE_KEYWORDS.joinToString("|") + ")\\b")
    val tokenRegex = Regex(
        "\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|//.*$|#.*$|\\b\\d+(?:\\.\\d+)?\\b|" + keywordPattern.pattern,
        RegexOption.MULTILINE,
    )
    var cursor = 0
    for (m in tokenRegex.findAll(code)) {
        if (m.range.first > cursor) {
            pushStyle(SpanStyle(color = base))
            append(code.substring(cursor, m.range.first))
            pop()
        }
        val token = m.value
        val rest = code.substring(m.range.last + 1)
        val color = when {
            token.startsWith("\"") || token.startsWith("'") -> {
                if ((lang == "json" || lang == "jsonc") && rest.trimStart().startsWith(":")) {
                    Color(0xFF7EE787)
                } else {
                    Color(0xFFA5D6FF)
                }
            }
            token.startsWith("//") || token.startsWith("#") -> Color(0xFF8B949E)
            token.firstOrNull()?.isDigit() == true -> Color(0xFF79C0FF)
            else -> Color(0xFFFF7B72)
        }
        pushStyle(SpanStyle(color = color))
        append(token)
        pop()
        cursor = m.range.last + 1
    }
    if (cursor < code.length) {
        pushStyle(SpanStyle(color = base))
        append(code.substring(cursor))
        pop()
    }
}

@Composable
private fun CodeSnippetCard(language: String, code: String) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = Color(0xFF0D0F13),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = language.ifBlank { "code" },
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = OneCoreTokens.Colors.TextMutedDark,
                )
                IconButton(
                    onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cb?.setPrimaryClip(ClipData.newPlainText("Code", code))
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        copied = true
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "Copy",
                        tint = if (copied) OneCoreTokens.Colors.Mint else OneCoreTokens.Colors.TextMutedDark,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            val highlighted = remember(language, code) { highlightCode(code, language) }
            Text(
                text = highlighted,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFE6EDF3),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            )
        }
    }
}
