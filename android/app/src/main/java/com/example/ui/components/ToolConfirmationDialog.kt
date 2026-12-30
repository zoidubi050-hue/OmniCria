package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.PendingToolProposal

/**
 * Mandatory manual confirmation dialog shown before OmniCria executes any external webhook,
 * REST API, or Home Assistant / IoT connector call.
 */
@Composable
fun ToolConfirmationDialog(
    proposal: PendingToolProposal,
    isExecuting: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var payloadText by remember(proposal) { mutableStateOf(proposal.payloadJson) }

    AlertDialog(
        onDismissRequest = { if (!isExecuting) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Outlined.Hub,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = "Confirmar ação externa",
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "O OmniCria nunca dispara webhooks ou dispositivos sem a sua aprovação manual:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${proposal.connector.name} · ${proposal.method}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = proposal.targetUrl,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary,
                )
                OutlinedTextField(
                    value = payloadText,
                    onValueChange = { payloadText = it },
                    label = { Text("Payload JSON (editável)") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 84.dp, max = 160.dp)
                        .testTag("tool_confirm_payload_input"),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isExecuting,
                onClick = { onConfirm(payloadText) },
                modifier = Modifier.testTag("tool_confirm_execute_button"),
            ) {
                if (isExecuting) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                } else {
                    Text("Executar agora")
                }
            }
        },
        dismissButton = {
            OutlinedButton(
                enabled = !isExecuting,
                onClick = onDismiss,
                modifier = Modifier.testTag("tool_confirm_cancel_button"),
            ) {
                Text("Cancelar")
            }
        },
    )
}
