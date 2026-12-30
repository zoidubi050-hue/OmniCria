package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import com.example.R
import com.example.ai.AndroidActionHub
import com.example.ai.AndroidActionType
import com.example.ai.PendingAndroidAction
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// -----------------------------------------------------------------------------
// Shared Card Shell + Expand Fullscreen Dialog
// -----------------------------------------------------------------------------

@Composable
private fun RichCardShell(
    icon: ImageVector,
    badge: String,
    title: String,
    subtitle: String = "",
    expandable: Boolean = true,
    headerExtra: (@Composable () -> Unit)? = null,
    expandedContent: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(6.dp)
                            .size(16.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = badge.uppercase(Locale("pt", "BR")),
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.5.sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                headerExtra?.invoke()
                if (expandable) {
                    IconButton(
                        onClick = { expanded = true },
                        modifier = Modifier.testTag("rich_expand_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.OpenInFull,
                            contentDescription = stringResource(R.string.rich_expand),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Box(modifier = Modifier.padding(14.dp)) {
                content()
            }
        }
    }

    if (expanded) {
        Dialog(
            onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = badge.uppercase(Locale("pt", "BR")),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            )
                            Text(
                                text = title.ifBlank { badge },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(
                            onClick = { expanded = false },
                            modifier = Modifier.testTag("rich_close_fullscreen_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.rich_close),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                    ) {
                        if (expandedContent != null) expandedContent() else content()
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 1. Interactive Comparison Table Card
// -----------------------------------------------------------------------------

@Composable
fun RichTableCard(
    headers: List<String>,
    rows: List<List<String>>,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    val tsv = remember(headers, rows) {
        buildString {
            appendLine(headers.joinToString("\t"))
            rows.forEach { appendLine(it.joinToString("\t")) }
        }.trim()
    }

    RichCardShell(
        icon = Icons.Outlined.TableChart,
        badge = "Tabela comparativa",
        title = "${rows.size} linha(s) · ${headers.size} coluna(s)",
        headerExtra = {
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(tsv))
                    copied = true
                },
                modifier = Modifier.testTag("copy_table_button"),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.rich_copy_table),
                    tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        expandedContent = {
            TableGridBody(headers = headers, rows = rows, maxBodyHeightDp = 900)
        },
    ) {
        TableGridBody(headers = headers, rows = rows, maxBodyHeightDp = 300)
    }
}

@Composable
private fun TableGridBody(
    headers: List<String>,
    rows: List<List<String>>,
    maxBodyHeightDp: Int,
) {
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(hScroll),
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
        ) {
            headers.forEach { cell ->
                Text(
                    text = cell.trim(),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .widthIn(min = 108.dp, max = 220.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .heightIn(max = maxBodyHeightDp.dp)
                .verticalScroll(vScroll),
        ) {
            rows.forEachIndexed { idx, row ->
                val bg = if (idx % 2 == 0) MaterialTheme.colorScheme.surface
                else MaterialTheme.colorScheme.surfaceContainerLow
                Row(modifier = Modifier.background(bg)) {
                    headers.indices.forEach { colIdx ->
                        val cell = row.getOrNull(colIdx).orEmpty().trim()
                        Text(
                            text = latexToReadableUnicode(cell),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .widthIn(min = 108.dp, max = 220.dp)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 2. LaTeX Scientific Formula Card
// -----------------------------------------------------------------------------

@Composable
fun RichLatexCard(formula: String) {
    val clipboard = LocalClipboardManager.current
    var showRaw by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val readable = remember(formula) { latexToReadableUnicode(formula) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    RichCardShell(
        icon = Icons.Outlined.Functions,
        badge = "Fórmula matemática",
        title = "",
        headerExtra = {
            IconButton(
                onClick = { showRaw = !showRaw },
                modifier = Modifier.testTag("toggle_latex_source_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Code,
                    contentDescription = stringResource(
                        if (showRaw) R.string.rich_formula_rendered else R.string.rich_formula_source
                    ),
                    tint = if (showRaw) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(formula))
                    copied = true
                },
                modifier = Modifier.testTag("copy_latex_button"),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.rich_copy_formula),
                    tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        expandedContent = {
            SelectionContainer {
                Text(
                    text = readable,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        lineHeight = 36.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = formula.trim(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        },
    ) {
        SelectionContainer {
            Text(
                text = if (showRaw) formula.trim() else readable,
                style = if (showRaw) {
                    MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily)
                } else {
                    MaterialTheme.typography.titleLarge.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 30.sp,
                    )
                },
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            )
        }
    }
}

fun latexToReadableUnicode(raw: String): String {
    var out = raw.trim()
        .removePrefix("$$").removeSuffix("$$")
        .removePrefix("$").removeSuffix("$")
        .replace(Regex("""\\frac\{([^{}]+)}\{([^{}]+)}""")) { "(${it.groupValues[1]}) / (${it.groupValues[2]})" }
        .replace(Regex("""\\sqrt\{([^{}]+)}""")) { "√(${it.groupValues[1]})" }
        .replace(Regex("""\\text\{([^{}]+)}""")) { it.groupValues[1] }
        .replace(Regex("""\\mathrm\{([^{}]+)}""")) { it.groupValues[1] }
        .replace(Regex("""\\mathbf\{([^{}]+)}""")) { it.groupValues[1] }

    val replacements = listOf(
        "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ", "\\Gamma" to "Γ",
        "\\delta" to "δ", "\\Delta" to "Δ", "\\epsilon" to "ε", "\\varepsilon" to "ε",
        "\\theta" to "θ", "\\Theta" to "Θ", "\\lambda" to "λ", "\\Lambda" to "Λ",
        "\\mu" to "μ", "\\nu" to "ν", "\\pi" to "π", "\\Pi" to "Π",
        "\\rho" to "ρ", "\\sigma" to "σ", "\\Sigma" to "Σ", "\\tau" to "τ",
        "\\phi" to "φ", "\\Phi" to "Φ", "\\omega" to "ω", "\\Omega" to "Ω",
        "\\infty" to "∞", "\\sum" to "∑", "\\prod" to "∏", "\\int" to "∫",
        "\\partial" to "∂", "\\nabla" to "∇", "\\pm" to "±", "\\mp" to "∓",
        "\\times" to "×", "\\cdot" to "·", "\\div" to "÷", "\\leq" to "≤",
        "\\le" to "≤", "\\geq" to "≥", "\\ge" to "≥", "\\neq" to "≠",
        "\\ne" to "≠", "\\approx" to "≈", "\\equiv" to "≡", "\\propto" to "∝",
        "\\rightarrow" to "→", "\\to" to "→", "\\Rightarrow" to "⇒",
        "\\leftrightarrow" to "↔", "\\Leftrightarrow" to "⇔",
        "\\forall" to "∀", "\\exists" to "∃", "\\in" to "∈", "\\notin" to "∉",
        "\\subset" to "⊂", "\\subseteq" to "⊆", "\\cup" to "∪", "\\cap" to "∩",
        "\\emptyset" to "∅", "\\degree" to "°", "\\circ" to "°",
        "\\left" to "", "\\right" to "", "\\," to " ", "\\;" to " ", "\\quad" to "  ",
    )
    for ((k, v) in replacements) {
        out = out.replace(k, v)
    }

    val supMap = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', 'n' to 'ⁿ', 'i' to 'ⁱ',
    )
    val subMap = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋',
    )
    out = out.replace(Regex("""\^\{([0-9+\-ni]+)}|\^([0-9+\-ni])""")) { m ->
        val txt = m.groupValues[1].ifEmpty { m.groupValues[2] }
        txt.map { supMap[it] ?: it }.joinToString("")
    }
    out = out.replace(Regex("""_\{([0-9+\-]+)}|_([0-9])""")) { m ->
        val txt = m.groupValues[1].ifEmpty { m.groupValues[2] }
        txt.map { subMap[it] ?: it }.joinToString("")
    }
    return out.replace("{", "").replace("}", "").trim()
}

// -----------------------------------------------------------------------------
// 3. Interactive Data Chart Card (bar, line, pie, function)
// -----------------------------------------------------------------------------

@Composable
fun RichChartCard(rawJson: String) {
    val parsed = remember(rawJson) { runCatching { JSONObject(rawJson) }.getOrNull() }
    if (parsed == null) {
        StreamingJsonPlaceholder("Gráfico interativo", Icons.Outlined.ShowChart)
        return
    }
    val type = parsed.optString("type", "bar").lowercase()
    val title = parsed.optString("title", "Visualização de dados")
    val subtitle = parsed.optString("subtitle", "")
    val unit = parsed.optString("unit", "")
    val labels = remember(parsed) {
        val arr = parsed.optJSONArray("labels") ?: JSONArray()
        List(arr.length()) { arr.optString(it) }
    }
    val values = remember(parsed) {
        val arr = parsed.optJSONArray("values") ?: JSONArray()
        List(arr.length()) { arr.optDouble(it, 0.0).toFloat() }
    }
    val expr = parsed.optString("expression", "")
    val xMin = parsed.optDouble("xMin", -6.0).toFloat()
    val xMax = parsed.optDouble("xMax", 6.0).toFloat()

    RichCardShell(
        icon = Icons.Outlined.ShowChart,
        badge = when (type) {
            "line" -> "Gráfico de linhas"
            "pie" -> "Gráfico de pizza"
            "function" -> "Função matemática"
            else -> "Gráfico de barras"
        },
        title = title,
        subtitle = if (subtitle.isNotBlank()) subtitle else if (expr.isNotBlank()) "f(x) = $expr" else "",
        expandedContent = {
            ChartInteractiveBody(type, labels, values, unit, expr, xMin, xMax, heightDp = 340)
        },
    ) {
        ChartInteractiveBody(type, labels, values, unit, expr, xMin, xMax, heightDp = 210)
    }
}

@Composable
private fun ChartInteractiveBody(
    type: String,
    labels: List<String>,
    values: List<Float>,
    unit: String,
    expression: String,
    xMin: Float,
    xMax: Float,
    heightDp: Int,
) {
    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
        MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f),
        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.65f),
    )
    val axisColor = MaterialTheme.colorScheme.outlineVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    var selectedIdx by remember { mutableIntStateOf(-1) }
    val numFormat = remember { Locale("pt", "BR") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (type == "function" && expression.isNotBlank()) {
            val safeMin = minOf(xMin, xMax)
            val safeMax = if (abs(xMax - xMin) < 0.01f) safeMin + 10f else maxOf(xMin, xMax)
            val samples = remember(expression, safeMin, safeMax) {
                val n = 120
                List(n + 1) { i ->
                    val x = safeMin + (safeMax - safeMin) * (i.toFloat() / n)
                    val y = evalMathExpr(expression, x.toDouble())
                    x to (if (y.isFinite()) y.toFloat() else Float.NaN)
                }
            }
            val lineColor = palette.first()
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heightDp.dp)
                    .pointerInput(samples) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            selectedIdx = (frac * (samples.size - 1)).toInt()
                        }
                    },
            ) {
                val validY = samples.map { it.second }.filter { it.isFinite() }
                if (validY.isEmpty()) return@Canvas
                val yMin = (validY.minOrNull() ?: -1f).let { if (it > 0f) 0f else it }
                val yMax = (validY.maxOrNull() ?: 1f).let { if (it < 0f) 0f else it }
                val spanY = (yMax - yMin).takeIf { it > 1e-4f } ?: 1f
                val pad = 16f
                val w = size.width - pad * 2
                val h = size.height - pad * 2

                fun mapX(x: Float) = pad + (x - safeMin) / (safeMax - safeMin) * w
                fun mapY(y: Float) = pad + (1f - (y - yMin) / spanY) * h

                // Axes
                if (0f in yMin..yMax) {
                    val y0 = mapY(0f)
                    drawLine(axisColor, Offset(pad, y0), Offset(size.width - pad, y0), strokeWidth = 2f)
                }
                if (0f in safeMin..safeMax) {
                    val x0 = mapX(0f)
                    drawLine(axisColor, Offset(x0, pad), Offset(x0, size.height - pad), strokeWidth = 2f)
                }

                val path = Path()
                var started = false
                samples.forEach { (x, y) ->
                    if (y.isFinite()) {
                        val px = mapX(x)
                        val py = mapY(y)
                        if (!started) {
                            path.moveTo(px, py)
                            started = true
                        } else {
                            path.lineTo(px, py)
                        }
                    } else {
                        started = false
                    }
                }
                drawPath(path, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))

                if (selectedIdx in samples.indices && samples[selectedIdx].second.isFinite()) {
                    val (sx, sy) = samples[selectedIdx]
                    drawCircle(color = lineColor, radius = 8f, center = Offset(mapX(sx), mapY(sy)))
                }
            }
            if (selectedIdx in samples.indices && samples[selectedIdx].second.isFinite()) {
                val (sx, sy) = samples[selectedIdx]
                Text(
                    text = String.format(numFormat, "x = %.2f  →  f(x) = %.3f", sx, sy),
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Text(
                    text = "Toque no gráfico para inspecionar pontos (x ∈ [${String.format(numFormat, "%.1f", safeMin)}, ${String.format(numFormat, "%.1f", safeMax)}])",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        if (values.isEmpty()) {
            Text(
                text = "Sem valores numéricos para exibir.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        when (type) {
            "pie" -> {
                val sum = values.map { abs(it) }.sum().takeIf { it > 0f } ?: 1f
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Canvas(modifier = Modifier.size((heightDp * 0.72f).dp)) {
                        var startAngle = -90f
                        values.forEachIndexed { idx, v ->
                            val sweep = (abs(v) / sum) * 360f
                            drawArc(
                                color = palette[idx % palette.size],
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = true,
                            )
                            startAngle += sweep
                        }
                        drawCircle(
                            color = onSurface.copy(alpha = 0f),
                            radius = size.minDimension * 0.1f,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        values.forEachIndexed { idx, v ->
                            val pct = (abs(v) / sum) * 100f
                            val label = labels.getOrNull(idx).orEmpty().ifBlank { "#${idx + 1}" }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { selectedIdx = idx }
                                    .padding(vertical = 2.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(palette[idx % palette.size]),
                                )
                                Text(
                                    text = "$label · ${String.format(numFormat, "%.1f%%", pct)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selectedIdx == idx) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            "line" -> {
                val maxV = (values.maxOrNull() ?: 1f)
                val minV = minOf(0f, values.minOrNull() ?: 0f)
                val span = (maxV - minV).takeIf { it > 1e-4f } ?: 1f
                val strokeColor = palette.first()
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp.dp)
                        .pointerInput(values) {
                            detectTapGestures { offset ->
                                val step = if (values.size > 1) size.width.toFloat() / (values.size - 1) else size.width.toFloat()
                                selectedIdx = ((offset.x + step / 2f) / step).toInt().coerceIn(0, values.lastIndex)
                            }
                        },
                ) {
                    val pad = 18f
                    val w = size.width - pad * 2
                    val h = size.height - pad * 2
                    val step = if (values.size > 1) w / (values.size - 1) else 0f
                    drawLine(axisColor, Offset(pad, size.height - pad), Offset(size.width - pad, size.height - pad), 2f)
                    val path = Path()
                    values.forEachIndexed { idx, v ->
                        val px = pad + idx * step
                        val py = pad + (1f - (v - minV) / span) * h
                        if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, strokeColor, style = Stroke(width = 4.5f, cap = StrokeCap.Round))
                    values.forEachIndexed { idx, v ->
                        val px = pad + idx * step
                        val py = pad + (1f - (v - minV) / span) * h
                        drawCircle(
                            color = if (selectedIdx == idx) onSurface else strokeColor,
                            radius = if (selectedIdx == idx) 9f else 6f,
                            center = Offset(px, py),
                        )
                    }
                }
            }

            else -> {
                val maxV = values.maxOfOrNull { abs(it) }?.takeIf { it > 1e-4f } ?: 1f
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp.dp)
                        .pointerInput(values) {
                            detectTapGestures { offset ->
                                val slot = size.width.toFloat() / values.size.coerceAtLeast(1)
                                selectedIdx = (offset.x / slot).toInt().coerceIn(0, values.lastIndex)
                            }
                        },
                ) {
                    val padX = 12f
                    val padY = 14f
                    val usableW = size.width - padX * 2
                    val usableH = size.height - padY * 2
                    val slotW = usableW / values.size.coerceAtLeast(1)
                    val barW = (slotW * 0.62f).coerceAtLeast(8f)
                    drawLine(axisColor, Offset(padX, size.height - padY), Offset(size.width - padX, size.height - padY), 2f)
                    values.forEachIndexed { idx, v ->
                        val ratio = (abs(v) / maxV).coerceIn(0f, 1f)
                        val bh = (ratio * usableH).coerceAtLeast(4f)
                        val left = padX + idx * slotW + (slotW - barW) / 2f
                        val top = size.height - padY - bh
                        val barColor = if (selectedIdx == idx) onSurface else palette[idx % palette.size]
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(left, top),
                            size = Size(barW, bh),
                            cornerRadius = CornerRadius(10f, 10f),
                        )
                    }
                }
            }
        }

        // Labels / selected summary
        if (type != "pie") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                values.forEachIndexed { idx, v ->
                    val label = labels.getOrNull(idx).orEmpty().ifBlank { "#${idx + 1}" }
                    val active = selectedIdx == idx
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selectedIdx = idx },
                    ) {
                        Text(
                            text = "$label: ${formatCompactNum(v, numFormat)}${if (unit.isNotBlank()) " $unit" else ""}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun formatCompactNum(v: Float, locale: Locale): String =
    if (abs(v - v.toInt()) < 0.001f) v.toInt().toString()
    else String.format(locale, "%.2f", v)

private const val MAX_MATH_EXPR_DEPTH = 48
private val PI_WORD_REGEX = Regex("\\bpi\\b")

// Safe recursive-descent math expression evaluator (no eval / no reflection)
private fun evalMathExpr(raw: String, x: Double): Double {
    if (raw.length > 240) return Double.NaN
    val tokens = raw.lowercase()
        .replace(" ", "")
        .replace("π", PI.toString())
        .replace(PI_WORD_REGEX, PI.toString())
    return try {
        object {
            var pos = -1
            var ch = 0
            var depth = 0
            fun nextChar() { ch = if (++pos < tokens.length) tokens[pos].code else -1 }
            fun eat(charToEat: Int): Boolean {
                if (ch == charToEat) { nextChar(); return true }
                return false
            }
            fun parse(): Double {
                nextChar()
                val v = parseExpression()
                return if (pos < tokens.length) Double.NaN else v
            }
            fun parseExpression(): Double {
                if (++depth > MAX_MATH_EXPR_DEPTH) return Double.NaN
                try {
                    var v = parseTerm()
                    while (true) {
                        v = when {
                            eat('+'.code) -> v + parseTerm()
                            eat('-'.code) -> v - parseTerm()
                            else -> return v
                        }
                    }
                } finally {
                    depth--
                }
            }
            fun parseTerm(): Double {
                if (++depth > MAX_MATH_EXPR_DEPTH) return Double.NaN
                try {
                    var v = parseFactor()
                    while (true) {
                        v = when {
                            eat('*'.code) -> v * parseFactor()
                            eat('/'.code) -> v / parseFactor()
                            else -> return v
                        }
                    }
                } finally {
                    depth--
                }
            }
            fun parseFactor(): Double {
                if (++depth > MAX_MATH_EXPR_DEPTH) return Double.NaN
                try {
                    if (eat('+'.code)) return parseFactor()
                    if (eat('-'.code)) return -parseFactor()
                    var v: Double
                    val startPos = pos
                    if (eat('('.code)) {
                        v = parseExpression()
                        eat(')'.code)
                    } else if (ch in '0'.code..'9'.code || ch == '.'.code) {
                        while (ch in '0'.code..'9'.code || ch == '.'.code) nextChar()
                        v = tokens.substring(startPos, pos).toDoubleOrNull() ?: return Double.NaN
                    } else if (ch in 'a'.code..'z'.code) {
                        while (ch in 'a'.code..'z'.code) nextChar()
                        val name = tokens.substring(startPos, pos)
                        v = when (name) {
                            "x" -> x
                            "e" -> Math.E
                            else -> {
                                val arg = parseFactor()
                                when (name) {
                                    "sin", "sen" -> sin(arg)
                                    "cos" -> cos(arg)
                                    "tan", "tg" -> tan(arg)
                                    "sqrt", "raiz" -> sqrt(arg)
                                    "abs" -> abs(arg)
                                    "exp" -> exp(arg)
                                    "ln" -> ln(arg)
                                    "log" -> log10(arg)
                                    else -> Double.NaN
                                }
                            }
                        }
                    } else {
                        return Double.NaN
                    }
                    if (eat('^'.code)) v = v.pow(parseFactor())
                    return v
                } finally {
                    depth--
                }
            }
        }.parse()
    } catch (_: Exception) {
        Double.NaN
    }
}

// -----------------------------------------------------------------------------
// 4. Product Card
// -----------------------------------------------------------------------------

@Composable
fun RichProductCard(rawJson: String) {
    val parsed = remember(rawJson) { runCatching { JSONObject(rawJson) }.getOrNull() }
    if (parsed == null) {
        StreamingJsonPlaceholder("Cartão de produto", Icons.Outlined.ShoppingBag)
        return
    }
    val context = LocalContext.current
    val title = parsed.optString("title", "Produto")
    val store = parsed.optString("store", "")
    val price = parsed.optString("price", "")
    val imageUrl = parsed.optString("imageUrl", "")
    val url = parsed.optString("url", "")
    val summary = parsed.optString("summary", "")

    RichCardShell(
        icon = Icons.Outlined.ShoppingBag,
        badge = if (store.isNotBlank()) "Produto · $store" else "Produto",
        title = title,
        subtitle = price,
        expandedContent = {
            if (imageUrl.startsWith("https://")) {
                SubcomposeAsyncImage(
                    model = imageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    error = {
                        ProductImageFallback()
                    },
                )
                Spacer(modifier = Modifier.height(14.dp))
            }
            if (price.isNotBlank()) {
                Text(
                    text = price,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            if (summary.isNotBlank()) {
                Text(summary, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Spacer(modifier = Modifier.height(14.dp))
            }
            if (AndroidActionHub.isSafeWebUrl(url)) {
                Button(
                    onClick = { AndroidActionHub.openExternalUrl(context, url) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("product_open_offer_button"),
                ) {
                    Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.rich_view_offer))
                }
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (imageUrl.startsWith("https://")) {
                SubcomposeAsyncImage(
                    model = imageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    error = { ProductImageFallback() },
                )
            } else {
                Box(modifier = Modifier.size(64.dp)) {
                    ProductImageFallback()
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (price.isNotBlank()) {
                    Text(
                        text = price,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (summary.isNotBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (AndroidActionHub.isSafeWebUrl(url)) {
                    TextButton(
                        onClick = { AndroidActionHub.openExternalUrl(context, url) },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("product_open_offer_inline"),
                    ) {
                        Text(stringResource(R.string.rich_view_offer))
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ProductImageFallback() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.ShoppingBag,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(26.dp),
        )
    }
}

// -----------------------------------------------------------------------------
// 5. Dynamic Map Card
// -----------------------------------------------------------------------------

@Composable
fun RichMapCard(rawJson: String) {
    val parsed = remember(rawJson) { runCatching { JSONObject(rawJson) }.getOrNull() }
    if (parsed == null) {
        StreamingJsonPlaceholder("Mapa dinâmico", Icons.Outlined.Map)
        return
    }
    val context = LocalContext.current
    val title = parsed.optString("title", "Local")
    val address = parsed.optString("address", "")
    val category = parsed.optString("category", "Local")
    val lat = if (parsed.has("lat") && !parsed.isNull("lat")) parsed.optDouble("lat") else null
    val lon = if (parsed.has("lon") && !parsed.isNull("lon")) parsed.optDouble("lon") else null
    val coordsText = if (lat != null && lon != null) {
        String.format(Locale.US, "%.4f, %.4f", lat, lon)
    } else ""

    RichCardShell(
        icon = Icons.Outlined.Map,
        badge = "Mapa · $category",
        title = title,
        subtitle = address.ifBlank { coordsText },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            val roadColor = MaterialTheme.colorScheme.surface
            val pinColor = MaterialTheme.colorScheme.primary
            val haloColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            val bgColor = MaterialTheme.colorScheme.surfaceContainerHigh
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(126.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bgColor),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stepX = size.width / 6f
                    val stepY = size.height / 4f
                    for (i in 1..5) drawLine(gridColor, Offset(i * stepX, 0f), Offset(i * stepX, size.height), 1.5f)
                    for (j in 1..3) drawLine(gridColor, Offset(0f, j * stepY), Offset(size.width, j * stepY), 1.5f)
                    drawLine(roadColor, Offset(0f, size.height * 0.68f), Offset(size.width, size.height * 0.34f), 9f)
                    drawLine(roadColor, Offset(size.width * 0.26f, 0f), Offset(size.width * 0.72f, size.height), 7f)
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.48f
                    drawCircle(haloColor, radius = 28f, center = Offset(cx, cy))
                    drawCircle(pinColor, radius = 11f, center = Offset(cx, cy))
                    drawCircle(Color.White, radius = 4f, center = Offset(cx, cy))
                }
                if (coordsText.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp),
                    ) {
                        Text(
                            text = coordsText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { AndroidActionHub.openMap(context, title, lat, lon, routeMode = false) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("map_open_button"),
                ) {
                    Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.rich_open_maps), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { AndroidActionHub.openMap(context, title, lat, lon, routeMode = true) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("map_route_button"),
                ) {
                    Icon(Icons.Outlined.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.rich_open_route), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 6. Live Data Card (Weather, Currencies, Verified Real-Time Info)
// -----------------------------------------------------------------------------

@Composable
fun RichLiveDataCard(rawJson: String) {
    val parsed = remember(rawJson) { runCatching { JSONObject(rawJson) }.getOrNull() }
    if (parsed == null) {
        StreamingJsonPlaceholder("Dados em tempo real", Icons.Outlined.Public)
        return
    }
    val context = LocalContext.current
    val category = parsed.optString("category", "Ao vivo")
    val title = parsed.optString("title", "Informações ao vivo")
    val subtitle = parsed.optString("subtitle", "")
    val primaryValue = parsed.optString("primaryValue", "")
    val source = parsed.optString("source", "")
    val sourceUrl = parsed.optString("sourceUrl", "")
    val metrics = remember(parsed) {
        val arr = parsed.optJSONArray("metrics") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(
                    Triple(
                        obj.optString("label"),
                        obj.optString("value"),
                        obj.optString("delta"),
                    )
                )
            }
        }
    }

    RichCardShell(
        icon = Icons.Outlined.Public,
        badge = "Ao vivo · $category",
        title = title,
        subtitle = subtitle,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (primaryValue.isNotBlank()) {
                Text(
                    text = primaryValue,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (metrics.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pair.forEach { (label, value, delta) ->
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = value,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (delta.isNotBlank()) {
                                            Text(
                                                text = delta,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when {
                                                    delta.startsWith("+") -> MaterialTheme.colorScheme.secondary
                                                    delta.startsWith("-") -> MaterialTheme.colorScheme.error
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (source.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Fonte: $source",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (AndroidActionHub.isSafeWebUrl(sourceUrl)) {
                        TextButton(
                            onClick = { AndroidActionHub.openExternalUrl(context, sourceUrl) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text(stringResource(R.string.rich_open_source))
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 7. Interactive Multiple-Choice Quiz Card
// -----------------------------------------------------------------------------

private data class QuizQuestionData(
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String,
)

@Composable
fun RichQuizCard(rawJson: String) {
    val parsed = remember(rawJson) { runCatching { JSONObject(rawJson) }.getOrNull() }
    if (parsed == null) {
        StreamingJsonPlaceholder("Quiz interativo", Icons.Outlined.Quiz)
        return
    }
    val title = parsed.optString("title", "Quiz rápido")
    val questions = remember(parsed) {
        val arr = parsed.optJSONArray("questions") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val qText = obj.optString("question").trim()
                val optsArr = obj.optJSONArray("options") ?: continue
                val opts = List(optsArr.length()) { optsArr.optString(it) }.filter { it.isNotBlank() }
                if (qText.isBlank() || opts.size < 2) continue
                val correct = obj.optInt("correctIndex", 0).coerceIn(0, opts.lastIndex)
                add(QuizQuestionData(qText, opts, correct, obj.optString("explanation", "")))
            }
        }
    }

    val answers = remember(rawJson) { mutableStateMapOf<Int, Int>() }
    val score = answers.entries.count { (idx, chosen) -> questions.getOrNull(idx)?.correctIndex == chosen }

    RichCardShell(
        icon = Icons.Outlined.Quiz,
        badge = "Quiz interativo",
        title = title,
        subtitle = if (answers.isNotEmpty()) stringResource(R.string.rich_quiz_score, score, questions.size) else "${questions.size} pergunta(s)",
        expandedContent = {
            QuizBody(questions, answers)
        },
    ) {
        QuizBody(questions, answers)
    }
}

@Composable
private fun QuizBody(
    questions: List<QuizQuestionData>,
    answers: MutableMap<Int, Int>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        questions.forEachIndexed { qIdx, q ->
            val picked = answers[qIdx]
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "${qIdx + 1}. ${q.question}",
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                q.options.forEachIndexed { oIdx, opt ->
                    val isPicked = picked == oIdx
                    val isCorrect = oIdx == q.correctIndex
                    val bgColor = when {
                        picked == null -> MaterialTheme.colorScheme.surface
                        isCorrect -> MaterialTheme.colorScheme.secondaryContainer
                        isPicked -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surface
                    }
                    val borderColor = when {
                        picked == null -> MaterialTheme.colorScheme.outlineVariant
                        isCorrect -> MaterialTheme.colorScheme.secondary
                        isPicked -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = bgColor,
                        border = BorderStroke(1.dp, borderColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = picked == null) { answers[qIdx] = oIdx }
                            .testTag("quiz_q${qIdx}_opt${oIdx}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = ('A' + oIdx).toString(),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = opt,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (picked != null && isCorrect) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = stringResource(R.string.rich_quiz_correct),
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else if (picked != null && isPicked) {
                                Icon(
                                    imageVector = Icons.Outlined.ErrorOutline,
                                    contentDescription = stringResource(R.string.rich_quiz_wrong),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                if (picked != null && q.explanation.isNotBlank()) {
                    Text(
                        text = q.explanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, start = 4.dp),
                    )
                }
            }
        }
        if (answers.isNotEmpty()) {
            OutlinedButton(
                onClick = { answers.clear() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("quiz_retry_button"),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.rich_quiz_retry))
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 8. Autonomous Agent Plan Card (safe steps + manual confirmation gate)
// -----------------------------------------------------------------------------

@Composable
fun RichAgentPlanCard(
    rawJson: String,
    onRequestAndroidAction: (PendingAndroidAction) -> Unit = {},
) {
    val parsed = remember(rawJson) { runCatching { JSONObject(rawJson) }.getOrNull() }
    if (parsed == null) {
        StreamingJsonPlaceholder("Plano autônomo", Icons.Outlined.AutoAwesome)
        return
    }
    val goal = parsed.optString("goal", "Plano de execução")
    val steps = remember(parsed) {
        val arr = parsed.optJSONArray("steps") ?: JSONArray()
        List(arr.length()) { arr.optJSONObject(it) }.filterNotNull()
    }
    val skippedSteps = remember(rawJson) { mutableStateMapOf<Int, Boolean>() }

    RichCardShell(
        icon = Icons.Outlined.AutoAwesome,
        badge = "Agente autônomo",
        title = goal,
        subtitle = "${steps.size} etapa(s)",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            steps.forEachIndexed { idx, step ->
                val title = step.optString("title", "Etapa ${idx + 1}")
                val detail = step.optString("detail", "")
                val status = step.optString("status", "safe").lowercase()
                val isSkipped = skippedSteps[idx] == true
                val actionObj = step.optJSONObject("androidAction")

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (status == "confirm" && !isSkipped) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = when {
                                    isSkipped -> Icons.Outlined.Close
                                    status == "done" || status == "safe" -> Icons.Outlined.CheckCircle
                                    else -> Icons.Outlined.Schedule
                                },
                                contentDescription = null,
                                tint = when {
                                    isSkipped -> MaterialTheme.colorScheme.onSurfaceVariant
                                    status == "done" || status == "safe" -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (detail.isNotBlank()) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (status == "confirm" && actionObj != null && !isSkipped) {
                            val pending = remember(actionObj) { parseAndroidAction(actionObj, title, detail) }
                            if (pending != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        onClick = { onRequestAndroidAction(pending) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("agent_confirm_step_$idx"),
                                    ) {
                                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.rich_agent_confirm), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = { skippedSteps[idx] = true },
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Text(stringResource(R.string.rich_agent_skip))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun parseAndroidAction(
    obj: JSONObject,
    fallbackTitle: String,
    fallbackSummary: String,
): PendingAndroidAction? {
    val typeStr = obj.optString("type").uppercase()
    val type = runCatching { AndroidActionType.valueOf(typeStr) }.getOrNull() ?: return null
    return PendingAndroidAction(
        id = UUID.randomUUID().toString(),
        type = type,
        title = obj.optString("title", fallbackTitle),
        summary = obj.optString("summary", fallbackSummary),
        primaryValue = obj.optString("primaryValue", ""),
        secondaryValue = obj.optString("secondaryValue", ""),
        latitude = if (obj.has("lat") && !obj.isNull("lat")) obj.optDouble("lat") else null,
        longitude = if (obj.has("lon") && !obj.isNull("lon")) obj.optDouble("lon") else null,
        hour = if (obj.has("hour") && !obj.isNull("hour")) obj.optInt("hour") else null,
        minute = if (obj.has("minute") && !obj.isNull("minute")) obj.optInt("minute") else null,
    )
}

@Composable
private fun StreamingJsonPlaceholder(label: String, icon: ImageVector) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(
                text = "Montando $label…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
