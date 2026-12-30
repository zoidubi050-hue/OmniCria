package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ReasoningTraceEntity
import com.example.ui.theme.JetBrainsMonoFamily
import org.json.JSONArray
import java.util.Locale

private data class TraceMemoryDisplay(
    val source: String,
    val label: String,
    val content: String,
    val dateFormatted: String,
)

/**
 * Discreet by default, expandable on-demand XAI (Explainability) panel showing:
 * MoE specialist routing, Affective/Theory-of-Mind reading, Safety Guardrail status,
 * Synthetic Simulation summary, vector-recalled memories, self-review findings,
 * epistemic confidence, and RL feedback controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReasoningReviewPanel(
    trace: ReasoningTraceEntity,
    onFeedback: ((messageId: Long, isPositive: Boolean, note: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(trace.id) { mutableStateOf(false) }
    var showCorrectionInput by remember(trace.id) { mutableStateOf(false) }
    var correctionNote by remember(trace.id) { mutableStateOf("") }

    val memories = remember(trace.recalledMemoriesJson) { parseMemoriesJson(trace.recalledMemoriesJson) }
    val findings = remember(trace.reviewFindingsJson) { parseStringArray(trace.reviewFindingsJson) }
    val improvements = remember(trace.improvementsJson) { parseStringArray(trace.improvementsJson) }
    val moeExperts = remember(trace.moeExpertsJson) { parseStringArray(trace.moeExpertsJson) }

    val durationLabel = remember(trace.totalDurationMs) {
        String.format(Locale("pt", "BR"), "%.1fs", trace.totalDurationMs / 1000.0)
    }

    val summaryParts = remember(trace, memories.size, moeExperts.size, durationLabel) {
        buildList {
            add(trace.depthLevel)
            if (moeExperts.isNotEmpty()) {
                add(if (moeExperts.size == 1) "1 especialista" else "${moeExperts.size} especialistas")
            }
            if (trace.reviewPasses > 0) {
                add(if (trace.reviewPasses == 1) "1 revisão" else "${trace.reviewPasses} revisões")
            }
            if (memories.isNotEmpty()) {
                add(if (memories.size == 1) "1 memória" else "${memories.size} memórias")
            }
            add(durationLabel)
        }.joinToString(" · ")
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("reasoning_panel_toggle_${trace.messageId}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Psychology,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = summaryParts,
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.weight(1f),
                )
                if (trace.guardrailStatus.isNotBlank()) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = trace.guardrailStatus,
                        tint = if (trace.guardrailStatus.startsWith("Bloqueado")) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.secondary
                        },
                        modifier = Modifier.size(14.dp),
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = stringResource(
                        if (expanded) R.string.cd_collapse_reasoning else R.string.cd_expand_reasoning
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(spring()),
                exit = fadeOut() + shrinkVertically(spring()),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    if (moeExperts.isNotEmpty()) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.Hub,
                            title = stringResource(R.string.xai_section_moe),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                moeExperts.forEach { expert ->
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                    ) {
                                        Text(
                                            text = expert,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (trace.affectiveState.isNotBlank() || trace.theoryOfMindNote.isNotBlank()) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.Mood,
                            title = stringResource(R.string.xai_section_affective),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (trace.affectiveState.isNotBlank()) {
                                    Text(
                                        text = "Tom detectado: ${trace.affectiveState}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                if (trace.theoryOfMindNote.isNotBlank()) {
                                    Text(
                                        text = trace.theoryOfMindNote,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    if (trace.guardrailStatus.isNotBlank() || trace.epistemicConfidence > 0) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.Shield,
                            title = stringResource(R.string.xai_section_guardrail),
                        ) {
                            val parts = buildList {
                                if (trace.guardrailStatus.isNotBlank()) add(trace.guardrailStatus)
                                if (trace.epistemicConfidence > 0) add("Confiança na leitura: ${trace.epistemicConfidence}%")
                            }
                            Text(
                                text = parts.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (trace.syntheticNote.isNotBlank()) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.Science,
                            title = stringResource(R.string.xai_section_synthetic),
                        ) {
                            Text(
                                text = trace.syntheticNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }

                    if (trace.strategy.isNotBlank()) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.AutoAwesome,
                            title = stringResource(R.string.reasoning_section_strategy),
                        ) {
                            Text(
                                text = trace.strategy,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    if (trace.toneAdaptation.isNotBlank()) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.Tune,
                            title = stringResource(R.string.reasoning_section_tone),
                        ) {
                            Text(
                                text = trace.toneAdaptation,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (memories.isNotEmpty()) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.History,
                            title = stringResource(R.string.reasoning_section_memories),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                memories.forEach { mem ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                        ) {
                                            Text(
                                                text = "${mem.source} · ${mem.dateFormatted} · ${mem.label}",
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = mem.content,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (findings.isNotEmpty() || improvements.isNotEmpty()) {
                        TraceSectionBlock(
                            icon = Icons.Outlined.CheckCircle,
                            title = stringResource(R.string.reasoning_section_review),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                findings.forEach { finding ->
                                    Text(
                                        text = "• $finding",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                improvements.forEach { imp ->
                                    Text(
                                        text = "✓ $imp",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }

                    if (onFeedback != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.xai_feedback_prompt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        showCorrectionInput = false
                                        onFeedback(trace.messageId, true, "")
                                    },
                                    modifier = Modifier.testTag("xai_feedback_up_${trace.messageId}"),
                                ) {
                                    Icon(
                                        imageVector = if (trace.userFeedback > 0) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                                        contentDescription = stringResource(R.string.cd_feedback_good),
                                        tint = if (trace.userFeedback > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        showCorrectionInput = true
                                        onFeedback(trace.messageId, false, "")
                                    },
                                    modifier = Modifier.testTag("xai_feedback_down_${trace.messageId}"),
                                ) {
                                    Icon(
                                        imageVector = if (trace.userFeedback < 0) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                                        contentDescription = stringResource(R.string.cd_feedback_bad),
                                        tint = if (trace.userFeedback < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (showCorrectionInput) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = correctionNote,
                                    onValueChange = { correctionNote = it },
                                    placeholder = { Text("O que posso melhorar? (lição)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("xai_correction_input_${trace.messageId}"),
                                )
                                Button(
                                    enabled = correctionNote.isNotBlank(),
                                    onClick = {
                                        onFeedback(trace.messageId, false, correctionNote.trim())
                                        correctionNote = ""
                                        showCorrectionInput = false
                                    },
                                    modifier = Modifier.testTag("xai_correction_save_${trace.messageId}"),
                                ) {
                                    Text("Salvar")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TraceSectionBlock(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        content()
    }
}

private fun parseMemoriesJson(raw: String): List<TraceMemoryDisplay> {
    if (raw.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(
                    TraceMemoryDisplay(
                        source = obj.optString("source"),
                        label = obj.optString("label"),
                        content = obj.optString("content"),
                        dateFormatted = obj.optString("date"),
                    )
                )
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun parseStringArray(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val value = arr.optString(i).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}
