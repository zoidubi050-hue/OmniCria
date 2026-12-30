package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ToolConnectorEntity

@Composable
fun ToolConnectorsSection(
    connectors: List<ToolConnectorEntity>,
    onSaveConnector: (ToolConnectorEntity, (String?) -> Unit) -> Unit,
    onDeleteConnector: (Long) -> Unit,
    onRequestTest: (ToolConnectorEntity) -> Unit,
) {
    var editingConnector by remember { mutableStateOf<ToolConnectorEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Hub,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Ferramentas, Webhooks & IoT",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            OutlinedButton(
                onClick = {
                    editingConnector = null
                    showEditor = true
                },
                modifier = Modifier.testTag("add_tool_connector_button"),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Adicionar")
            }
        }

        Text(
            text = "Conecte APIs REST, webhooks ou Home Assistant. Nenhuma chamada externa é disparada sem confirmação manual.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (connectors.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Nenhum conector externo cadastrado ainda.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            connectors.forEach { connector ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${connector.name} · ${connector.category}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${connector.httpMethod} ${connector.endpointUrl}",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onRequestTest(connector) },
                                    modifier = Modifier.testTag("test_connector_${connector.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = "Testar ${connector.name}",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        editingConnector = connector
                                        showEditor = true
                                    },
                                    modifier = Modifier.testTag("edit_connector_${connector.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Editar ${connector.name}",
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteConnector(connector.id) },
                                    modifier = Modifier.testTag("delete_connector_${connector.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Excluir ${connector.name}",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        ConnectorEditorDialog(
            initial = editingConnector,
            onDismiss = { showEditor = false },
            onSave = { entity, onError ->
                onSaveConnector(entity) { err ->
                    if (err == null) showEditor = false else onError(err)
                }
            },
        )
    }
}

@Composable
private fun ConnectorEditorDialog(
    initial: ToolConnectorEntity?,
    onDismiss: () -> Unit,
    onSave: (ToolConnectorEntity, (String) -> Unit) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var category by remember { mutableStateOf(initial?.category ?: "WEBHOOK") }
    var endpointUrl by remember { mutableStateOf(initial?.endpointUrl.orEmpty()) }
    var method by remember { mutableStateOf(initial?.httpMethod ?: "POST") }
    var authHeaderName by remember { mutableStateOf(initial?.authHeaderName.orEmpty()) }
    var authHeaderValue by remember { mutableStateOf(initial?.authHeaderValue.orEmpty()) }
    var payloadTemplate by remember { mutableStateOf(initial?.defaultPayloadTemplate ?: """{"command":"{{prompt}}"}""") }
    var allowLocal by remember { mutableStateOf(initial?.allowLocalNetwork ?: false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Novo conector" else "Editar conector") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome (ex.: Luz da Sala)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("connector_name_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("WEBHOOK", "IOT", "REST_API").forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat) },
                        )
                    }
                }
                OutlinedTextField(
                    value = endpointUrl,
                    onValueChange = { endpointUrl = it },
                    label = { Text("URL HTTPS (ou LAN se ativado)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("connector_url_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("POST", "GET", "PUT").forEach { m ->
                        FilterChip(
                            selected = method == m,
                            onClick = { method = m },
                            label = { Text(m) },
                        )
                    }
                }
                OutlinedTextField(
                    value = authHeaderName,
                    onValueChange = { authHeaderName = it },
                    label = { Text("Header auth opcional (ex.: Authorization)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = authHeaderValue,
                    onValueChange = { authHeaderValue = it },
                    label = { Text("Valor do header (armazenado localmente)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = payloadTemplate,
                    onValueChange = { payloadTemplate = it },
                    label = { Text("Template JSON ({{prompt}})") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Permitir rede local (HTTP LAN)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Switch(
                        checked = allowLocal,
                        onCheckedChange = { allowLocal = it },
                    )
                }
                if (errorText != null) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = name.trim()
                    if (cleanName.isEmpty()) {
                        errorText = "Informe um nome para o conector."
                        return@Button
                    }
                    val entity = ToolConnectorEntity(
                        id = initial?.id ?: 0L,
                        name = cleanName,
                        category = category,
                        endpointUrl = endpointUrl.trim(),
                        httpMethod = method,
                        authHeaderName = authHeaderName.trim(),
                        authHeaderValue = authHeaderValue.trim(),
                        defaultPayloadTemplate = payloadTemplate.trim().ifBlank { "{}" },
                        allowLocalNetwork = allowLocal,
                        isEnabled = true,
                        lastCalledAt = initial?.lastCalledAt,
                    )
                    onSave(entity) { err -> errorText = err }
                },
                modifier = Modifier.testTag("connector_save_button"),
            ) {
                Text("Salvar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        },
    )
}
