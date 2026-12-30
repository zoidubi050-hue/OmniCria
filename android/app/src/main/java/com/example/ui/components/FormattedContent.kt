package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ai.AndroidActionHub
import com.example.ai.PendingAndroidAction
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.delay

private sealed interface ContentBlock {
    data class Prose(val text: String) : ContentBlock
    data class Code(val language: String, val code: String) : ContentBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : ContentBlock
    data class Latex(val formula: String) : ContentBlock
    data class Chart(val json: String) : ContentBlock
    data class Quiz(val json: String) : ContentBlock
    data class Product(val json: String) : ContentBlock
    data class MapCard(val json: String) : ContentBlock
    data class LiveData(val json: String) : ContentBlock
    data class AgentPlan(val json: String) : ContentBlock
}

@Composable
fun FormattedContent(
    text: String,
    modifier: Modifier = Modifier,
    onRequestAndroidAction: (PendingAndroidAction) -> Unit = {},
) {
    val blocks = remember(text) { parseRichBlocks(text) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is ContentBlock.Prose -> ProseBlock(text = block.text)
                is ContentBlock.Code -> CodeBlockCard(language = block.language, code = block.code)
                is ContentBlock.Table -> RichTableCard(headers = block.headers, rows = block.rows)
                is ContentBlock.Latex -> RichLatexCard(formula = block.formula)
                is ContentBlock.Chart -> RichChartCard(rawJson = block.json)
                is ContentBlock.Quiz -> RichQuizCard(rawJson = block.json)
                is ContentBlock.Product -> RichProductCard(rawJson = block.json)
                is ContentBlock.MapCard -> RichMapCard(rawJson = block.json)
                is ContentBlock.LiveData -> RichLiveDataCard(rawJson = block.json)
                is ContentBlock.AgentPlan -> RichAgentPlanCard(
                    rawJson = block.json,
                    onRequestAndroidAction = onRequestAndroidAction,
                )
            }
        }
    }
}

@Composable
private fun ProseBlock(text: String) {
    val lines = remember(text) { text.lines() }
    val bodyStyle = MaterialTheme.typography.bodyLarge
    val h1Style = MaterialTheme.typography.headlineSmall
    val h2Style = MaterialTheme.typography.titleMedium
    val codeSpanColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val onSurface = MaterialTheme.colorScheme.onSurface
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val linkColor = MaterialTheme.colorScheme.primary

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { rawLine ->
            val line = rawLine.trimEnd()
            val orderedMatch = ORDERED_LIST_REGEX.matchEntire(line.trimStart())
            when {
                line.isBlank() -> Spacer(modifier = Modifier.height(2.dp))
                line.startsWith("### ") -> RichLinkableText(
                    raw = line.removePrefix("### "),
                    style = h2Style.copy(color = onSurface),
                    codeBg = codeSpanColor,
                    textColor = onSurface,
                    linkColor = linkColor,
                )
                line.startsWith("## ") -> RichLinkableText(
                    raw = line.removePrefix("## "),
                    style = h2Style.copy(fontSize = 17.sp, color = onSurface),
                    codeBg = codeSpanColor,
                    textColor = onSurface,
                    linkColor = linkColor,
                )
                line.startsWith("# ") -> RichLinkableText(
                    raw = line.removePrefix("# "),
                    style = h1Style.copy(color = onSurface),
                    codeBg = codeSpanColor,
                    textColor = onSurface,
                    linkColor = linkColor,
                )
                line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "•",
                            style = bodyStyle.copy(color = linkColor, fontWeight = FontWeight.Bold),
                        )
                        RichLinkableText(
                            raw = line.drop(2),
                            style = bodyStyle.copy(color = onSurface),
                            codeBg = codeSpanColor,
                            textColor = onSurface,
                            linkColor = linkColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                orderedMatch != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${orderedMatch.groupValues[1]}.",
                            style = bodyStyle.copy(color = linkColor, fontWeight = FontWeight.SemiBold),
                        )
                        RichLinkableText(
                            raw = orderedMatch.groupValues[2],
                            style = bodyStyle.copy(color = onSurface),
                            codeBg = codeSpanColor,
                            textColor = onSurface,
                            linkColor = linkColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                line.startsWith("> ") -> {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        RichLinkableText(
                            raw = line.removePrefix("> "),
                            style = bodyStyle.copy(color = subtle, fontStyle = FontStyle.Italic),
                            codeBg = codeSpanColor,
                            textColor = subtle,
                            linkColor = linkColor,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                else -> RichLinkableText(
                    raw = line,
                    style = bodyStyle.copy(color = onSurface),
                    codeBg = codeSpanColor,
                    textColor = onSurface,
                    linkColor = linkColor,
                )
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun RichLinkableText(
    raw: String,
    style: TextStyle,
    codeBg: Color,
    textColor: Color,
    linkColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val annotated = remember(raw, codeBg, textColor, linkColor) {
        buildInlineAnnotated(raw, codeBg, textColor, linkColor)
    }
    val hasLinks = remember(annotated) {
        annotated.getStringAnnotations(tag = "URL", start = 0, end = annotated.length).isNotEmpty()
    }
    if (hasLinks) {
        ClickableText(
            text = annotated,
            style = style,
            modifier = modifier,
            onClick = { offset ->
                annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                    .firstOrNull()?.item?.let { url ->
                        AndroidActionHub.openExternalUrl(context, url)
                    }
            },
        )
    } else {
        SelectionContainer(modifier = modifier) {
            Text(text = annotated, style = style)
        }
    }
}

@Composable
private fun CodeBlockCard(
    language: String,
    code: String,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = language.ifBlank { "código" },
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                    modifier = Modifier.testTag("copy_code_button"),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(
                            if (copied) R.string.action_copied else R.string.action_copy
                        ),
                        tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            SelectionContainer {
                Text(
                    text = code,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                )
            }
        }
    }
}

private val ORDERED_LIST_REGEX = Regex("""^(\d+)[.)]\s+(.+)$""")
private val FENCE_BLOCK_REGEX = Regex("```([a-zA-Z0-9_+#.-]*)\\r?\\n([\\s\\S]*?)```")
private val LATEX_BLOCK_REGEX = Regex("""\$\$([\s\S]*?)\$\$""")
private val TABLE_SEP_REGEX = Regex("""^\s*\|?(\s*:?-{2,}:?\s*\|)+\s*:?-{2,}:?\s*\|?\s*$""")

private fun parseRichBlocks(text: String): List<ContentBlock> {
    val result = mutableListOf<ContentBlock>()
    var cursor = 0
    for (match in FENCE_BLOCK_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            appendProseLatexAndTables(text.substring(cursor, match.range.first), result)
        }
        val lang = match.groupValues[1].trim().lowercase()
        val body = match.groupValues[2].trimEnd()
        result.add(classifyFencedBlock(lang, body))
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        val remaining = text.substring(cursor)
        val openIdx = remaining.indexOf("```")
        if (openIdx >= 0) {
            val before = remaining.substring(0, openIdx)
            if (before.isNotBlank()) appendProseLatexAndTables(before, result)
            val fenceBody = remaining.substring(openIdx + 3)
            val firstNewline = fenceBody.indexOf('\n')
            if (firstNewline >= 0) {
                val lang = fenceBody.substring(0, firstNewline).trim().lowercase()
                val body = fenceBody.substring(firstNewline + 1)
                result.add(classifyFencedBlock(lang, body))
            } else {
                result.add(ContentBlock.Code("", fenceBody))
            }
        } else {
            appendProseLatexAndTables(remaining, result)
        }
    }
    return result
}

private fun classifyFencedBlock(lang: String, body: String): ContentBlock = when (lang) {
    "chart" -> ContentBlock.Chart(body)
    "quiz" -> ContentBlock.Quiz(body)
    "product" -> ContentBlock.Product(body)
    "map" -> ContentBlock.MapCard(body)
    "live" -> ContentBlock.LiveData(body)
    "agent_plan", "agent-plan" -> ContentBlock.AgentPlan(body)
    "latex", "math" -> ContentBlock.Latex(body)
    else -> ContentBlock.Code(lang, body)
}

private fun appendProseLatexAndTables(chunk: String, out: MutableList<ContentBlock>) {
    var cursor = 0
    for (m in LATEX_BLOCK_REGEX.findAll(chunk)) {
        if (m.range.first > cursor) {
            appendProseAndTables(chunk.substring(cursor, m.range.first), out)
        }
        val formula = m.groupValues[1].trim()
        if (formula.isNotEmpty()) out.add(ContentBlock.Latex(formula))
        cursor = m.range.last + 1
    }
    if (cursor < chunk.length) {
        appendProseAndTables(chunk.substring(cursor), out)
    }
}

private fun appendProseAndTables(chunk: String, out: MutableList<ContentBlock>) {
    val lines = chunk.lines()
    val proseBuf = mutableListOf<String>()

    fun flushProse() {
        val txt = proseBuf.joinToString("\n").trim()
        if (txt.isNotEmpty()) out.add(ContentBlock.Prose(txt))
        proseBuf.clear()
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val next = lines.getOrNull(i + 1)
        if (line.contains('|') && next != null && TABLE_SEP_REGEX.matches(next)) {
            val headers = splitTableRow(line)
            val rows = mutableListOf<List<String>>()
            var j = i + 2
            while (j < lines.size && lines[j].contains('|') && lines[j].trim().isNotEmpty()) {
                rows.add(splitTableRow(lines[j]))
                j++
            }
            if (headers.size >= 2 && rows.isNotEmpty()) {
                flushProse()
                out.add(ContentBlock.Table(headers, rows))
                i = j
                continue
            }
        }
        proseBuf.add(line)
        i++
    }
    flushProse()
}

private fun splitTableRow(line: String): List<String> =
    line.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split('|')
        .map { it.trim() }

private fun buildInlineAnnotated(
    line: String,
    codeBg: Color,
    textColor: Color,
    linkColor: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < line.length) {
        when {
            line[i] == '[' -> {
                val closeBracket = line.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < line.length && line[closeBracket + 1] == '(') {
                    val closeParen = line.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = line.substring(i + 1, closeBracket)
                        val url = line.substring(closeBracket + 2, closeParen).trim()
                        if (AndroidActionHub.isSafeWebUrl(url)) {
                            val startIdx = length
                            append(label)
                            addStyle(
                                SpanStyle(
                                    color = linkColor,
                                    fontWeight = FontWeight.Medium,
                                    textDecoration = TextDecoration.Underline,
                                ),
                                startIdx,
                                length,
                            )
                            addStringAnnotation(tag = "URL", annotation = url, start = startIdx, end = length)
                            i = closeParen + 1
                            continue
                        }
                    }
                }
                append(line[i])
                i++
            }
            line.startsWith("https://", i) || line.startsWith("http://", i) -> {
                var end = i
                while (end < line.length && !line[end].isWhitespace() && line[end] !in listOf(')', ']', '>', '"', '\'')) {
                    end++
                }
                val rawUrl = line.substring(i, end).trimEnd('.', ',', ';', ':')
                if (AndroidActionHub.isSafeWebUrl(rawUrl) && rawUrl.length > 10) {
                    val startIdx = length
                    append(rawUrl)
                    addStyle(
                        SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline,
                        ),
                        startIdx,
                        length,
                    )
                    addStringAnnotation(tag = "URL", annotation = rawUrl, start = startIdx, end = length)
                    i += rawUrl.length
                } else {
                    append(line[i])
                    i++
                }
            }
            line.startsWith("**", i) -> {
                val end = line.indexOf("**", i + 2)
                if (end > i + 2) {
                    val startIdx = length
                    append(line.substring(i + 2, end))
                    addStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = textColor), startIdx, length)
                    i = end + 2
                } else {
                    append(line[i])
                    i++
                }
            }
            line[i] == '`' -> {
                val end = line.indexOf('`', i + 1)
                if (end > i + 1) {
                    val startIdx = length
                    append(line.substring(i + 1, end))
                    addStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 13.sp,
                            background = codeBg,
                            color = textColor,
                        ),
                        startIdx,
                        length,
                    )
                    i = end + 1
                } else {
                    append(line[i])
                    i++
                }
            }
            line[i] == '$' && (i + 1 < line.length && line[i + 1] != ' ' && line[i + 1] != '$') -> {
                val end = line.indexOf('$', i + 1)
                if (end > i + 1 && end - i < 80) {
                    val startIdx = length
                    val rendered = latexToReadableUnicode(line.substring(i + 1, end))
                    append(rendered)
                    addStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontStyle = FontStyle.Italic,
                            color = textColor,
                        ),
                        startIdx,
                        length,
                    )
                    i = end + 1
                } else {
                    append(line[i])
                    i++
                }
            }
            line[i] == '*' && (i + 1 < line.length && line[i + 1] != ' ') -> {
                val end = line.indexOf('*', i + 1)
                if (end > i + 1) {
                    val startIdx = length
                    append(line.substring(i + 1, end))
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), startIdx, length)
                    i = end + 1
                } else {
                    append(line[i])
                    i++
                }
            }
            else -> {
                append(line[i])
                i++
            }
        }
    }
}
