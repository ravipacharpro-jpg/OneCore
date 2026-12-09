package ai.onecore.core.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val HEADING_REGEX = Regex("^(#{1,4})\\s+(.+)$")
private val BULLET_REGEX = Regex("^(\\s*)([-*+])\\s+(.+)$")
private val NUM_REGEX = Regex("^(\\s*)(\\d+\\.)\\s+(.+)$")
private val ANY_LIST_REGEX = Regex("^\\s*(?:[-*+]|\\d+\\.)\\s+.+$")
private val SIMPLE_INLINE_REGEX = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`")
private val RICH_INLINE_REGEX = Regex(
    "\\*\\*\\*(.+?)\\*\\*\\*|" +
        "\\*\\*(.+?)\\*\\*|" +
        "__(.+?)__|" +
        "~~(.+?)~~|" +
        "`([^`]+)`|" +
        "\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|" +
        "(?<![\\w*])\\*([^\\s*][^*]*?[^\\s*]|[^\\s*])\\*(?![\\w*])",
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
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.TextBlock -> {
                    if (!richOpenCodeMode) {
                        val annotated = remember(block.text, textColor) { formatInlineMarkdown(block.text, textColor, rich = false) }
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                        )
                    } else {
                        OpenCodeRichTextBlock(text = block.text, textColor = textColor)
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
private fun OpenCodeRichTextBlock(text: String, textColor: Color) {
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
            // Horizontal rule
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                idx++
                continue
            }
            // Headings (# to ####)
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val content = headingMatch.groupValues[2]
                val style = when (level) {
                    1 -> MaterialTheme.typography.titleMedium
                    2 -> MaterialTheme.typography.titleSmall
                    else -> MaterialTheme.typography.bodyLarge
                }
                Text(
                    text = formatInlineMarkdown(content, textColor, rich = true),
                    style = style.copy(fontWeight = FontWeight.Bold),
                    color = textColor,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                )
                idx++
                continue
            }
            // Blockquote (> ...)
            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                while (idx < lines.size && lines[idx].trim().startsWith(">")) {
                    quoteLines.add(lines[idx].trim().removePrefix(">").trimStart())
                    idx++
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .background(OneCoreTokens.Colors.Mint.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                        .padding(vertical = 6.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(OneCoreTokens.Colors.Mint, RoundedCornerShape(2.dp)),
                    )
                    Text(
                        text = formatInlineMarkdown(quoteLines.joinToString("\n"), textColor.copy(alpha = 0.9f), rich = true),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor.copy(alpha = 0.9f),
                    )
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
                                            text = formatInlineMarkdown(cell, textColor, rich = true),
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
            // Bullet list (- , * , + )
            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                val indentLevel = (bulletMatch.groupValues[1].length / 2).coerceAtMost(3)
                val content = bulletMatch.groupValues[3]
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
                        text = formatInlineMarkdown(content, textColor, rich = true),
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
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
                        text = formatInlineMarkdown(content, textColor, rich = true),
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
                    ANY_LIST_REGEX.matches(next)
                ) {
                    break
                }
                para.append('\n').append(next)
                idx++
            }
            Text(
                text = formatInlineMarkdown(para.toString(), textColor, rich = true),
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
        }
    }
}

private fun formatInlineMarkdown(text: String, baseColor: Color, rich: Boolean = false): AnnotatedString = buildAnnotatedString {
    if (!rich) {
        var idx = 0
        for (m in SIMPLE_INLINE_REGEX.findAll(text)) {
            if (m.range.first > idx) append(text.substring(idx, m.range.first))
            val boldGroup = m.groups[1]?.value ?: m.groups[2]?.value
            val codeGroup = m.groups[3]?.value
            if (boldGroup != null) {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = baseColor))
                append(boldGroup)
                pop()
            } else if (codeGroup != null) {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = OneCoreTokens.Colors.Mint))
                append(codeGroup)
                pop()
            }
            idx = m.range.last + 1
        }
        if (idx < text.length) append(text.substring(idx))
        return@buildAnnotatedString
    }

    var idx = 0
    for (m in RICH_INLINE_REGEX.findAll(text)) {
        if (m.range.first > idx) append(text.substring(idx, m.range.first))
        val boldItalic = m.groups[1]?.value
        val bold = m.groups[2]?.value ?: m.groups[3]?.value
        val strike = m.groups[4]?.value
        val code = m.groups[5]?.value
        val linkText = m.groups[6]?.value
        val linkUrl = m.groups[7]?.value
        val italic = m.groups[8]?.value
        when {
            boldItalic != null -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic, color = baseColor))
                append(boldItalic)
                pop()
            }
            bold != null -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = baseColor))
                append(bold)
                pop()
            }
            strike != null -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = baseColor.copy(alpha = 0.65f)))
                append(strike)
                pop()
            }
            code != null -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = OneCoreTokens.Colors.Mint))
                append(code)
                pop()
            }
            linkText != null && linkUrl != null -> {
                pushLink(
                    LinkAnnotation.Url(
                        url = linkUrl,
                        styles = TextLinkStyles(
                            style = SpanStyle(color = OneCoreTokens.Colors.Mint, textDecoration = TextDecoration.Underline),
                        ),
                    ),
                )
                append(linkText)
                pop()
            }
            italic != null -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic, color = baseColor))
                append(italic)
                pop()
            }
        }
        idx = m.range.last + 1
    }
    if (idx < text.length) append(text.substring(idx))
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
            Text(
                text = code,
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
