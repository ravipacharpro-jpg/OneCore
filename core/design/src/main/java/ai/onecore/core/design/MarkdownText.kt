package ai.onecore.core.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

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
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.TextBlock -> {
                    val annotated = remember(block.text, textColor) { formatInlineMarkdown(block.text, textColor) }
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }
                is MarkdownBlock.CodeBlock -> {
                    CodeSnippetCard(language = block.language, code = block.code)
                }
            }
        }
    }
}

private fun formatInlineMarkdown(text: String, baseColor: Color): AnnotatedString = buildAnnotatedString {
    val boldRegex = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`")
    var idx = 0
    for (m in boldRegex.findAll(text)) {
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
