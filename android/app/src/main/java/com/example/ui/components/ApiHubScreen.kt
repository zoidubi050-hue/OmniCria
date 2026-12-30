package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ai.CustomAiConfig
import com.example.ai.CustomConnectionTestResult
import com.example.api.ApiServerState
import com.example.api.ApiTestResult
import com.example.data.ApiKeyEntity
import com.example.data.ApiRequestLogEntity
import com.example.data.ToolConnectorEntity
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SnippetLang { CURL, PYTHON, JS }

@Composable
fun ApiHubScreen(
    serverState: ApiServerState,
    apiKeys: List<ApiKeyEntity>,
    requestLogs: List<ApiRequestLogEntity>,
    newlyCreatedKeyPlaintext: String?,
    testResult: ApiTestResult?,
    isTesting: Boolean,
    customAiConfig: CustomAiConfig,
    customAiTestResult: CustomConnectionTestResult?,
    isTestingCustomAi: Boolean,
    onSaveCustomAiConfig: (CustomAiConfig) -> Unit,
    onClearCustomAiConfig: () -> Unit,
    onTestCustomAiConnection: (CustomAiConfig) -> Unit,
    onClearCustomAiTestResult: () -> Unit,
    onToggleLan: (Boolean) -> Unit,
    onChangePort: (Int) -> Unit,
    onCreateKey: (String) -> Unit,
    onDismissNewKey: () -> Unit,
    onRevokeKey: (Long) -> Unit,
    onDeleteKey: (Long) -> Unit,
    onTestHealth: () -> Unit,
    onTestGenerate: (apiKey: String, prompt: String) -> Unit,
    onClearLogs: () -> Unit,
    onBack: () -> Unit,
    toolConnectors: List<ToolConnectorEntity> = emptyList(),
    onSaveToolConnector: (ToolConnectorEntity, (String?) -> Unit) -> Unit = { _, _ -> },
    onDeleteToolConnector: (Long) -> Unit = {},
    onRequestToolTest: (ToolConnectorEntity) -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    var showCreateKeyDialog by remember { mutableStateOf(false) }
    var showPortDialog by remember { mutableStateOf(false) }
    var snippetLang by remember { mutableStateOf(SnippetLang.CURL) }
    var testKeyInput by remember { mutableStateOf("") }
    var testPromptInput by remember { mutableStateOf("Escreva um haicai sobre tecnologia em português.") }
    var copiedUrl by remember { mutableStateOf(false) }
    var copiedSnippet by remember { mutableStateOf(false) }

    LaunchedEffect(newlyCreatedKeyPlaintext) {
        if (!newlyCreatedKeyPlaintext.isNullOrBlank()) {
            testKeyInput = newlyCreatedKeyPlaintext
        }
    }

    LaunchedEffect(copiedUrl) {
        if (copiedUrl) {
            delay(1600)
            copiedUrl = false
        }
    }
    LaunchedEffect(copiedSnippet) {
        if (copiedSnippet) {
            delay(1600)
            copiedSnippet = false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("api_hub_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.cd_close_api_hub),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.api_hub_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = stringResource(R.string.api_hub_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // 0. Custom AI Engine / Personalized API Card
                item(key = "custom_ai_provider_card") {
                    CustomAiProviderCard(
                        currentConfig = customAiConfig,
                        testResult = customAiTestResult,
                        isTesting = isTestingCustomAi,
                        onSaveConfig = onSaveCustomAiConfig,
                        onClearConfig = onClearCustomAiConfig,
                        onTestConnection = onTestCustomAiConnection,
                        onClearTestResult = onClearCustomAiTestResult,
                    )
                }

                // 1. Server Status Card
                item(key = "server_card") {
                    ServerStatusCard(
                        serverState = serverState,
                        copiedUrl = copiedUrl,
                        onCopyUrl = {
                            clipboard.setText(AnnotatedString(serverState.baseUrl))
                            copiedUrl = true
                        },
                        onToggleLan = onToggleLan,
                        onEditPort = { showPortDialog = true },
                    )
                }

                // 2. API Keys Section
                item(key = "keys_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.api_keys_section),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Button(
                            onClick = { showCreateKeyDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("create_api_key_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.api_new_key))
                        }
                    }
                }

                if (apiKeys.isEmpty()) {
                    item(key = "keys_empty") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.api_keys_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    items(apiKeys, key = { "key_${it.id}" }) { key ->
                        ApiKeyRowCard(
                            apiKey = key,
                            onRevoke = { onRevokeKey(key.id) },
                            onDelete = { onDeleteKey(key.id) },
                        )
                    }
                }

                // 3. Endpoints & Code Snippets
                item(key = "docs_section") {
                    val keyPlaceholder = testKeyInput.takeIf { it.startsWith("oc_") } ?: "oc_SUA_CHAVE"
                    val snippet = remember(snippetLang, serverState.baseUrl, keyPlaceholder) {
                        buildCodeSnippet(snippetLang, serverState.baseUrl, keyPlaceholder)
                    }

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.api_docs_section),
                                style = MaterialTheme.typography.titleMedium,
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                EndpointBadgeRow("GET", "/v1/health", "Status público do servidor")
                                EndpointBadgeRow("GET", "/v1/openapi.json", "Especificação OpenAPI 3.1")
                                EndpointBadgeRow("POST", "/v1/generate", "Geração universal (texto, arte, áudio, canvas)")
                                EndpointBadgeRow("POST", "/v1/chat/completions", "Formato compatível com chat completions")
                                EndpointBadgeRow("GET", "/v1/sessions", "Lista conversas salvas neste aparelho")
                                EndpointBadgeRow("GET", "/v1/sessions/{id}", "Mensagens e metadados de uma sessão")
                            }

                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                SnippetLang.entries.forEachIndexed { idx, lang ->
                                    SegmentedButton(
                                        selected = snippetLang == lang,
                                        onClick = { snippetLang = lang },
                                        shape = SegmentedButtonDefaults.itemShape(
                                            index = idx,
                                            count = SnippetLang.entries.size,
                                        ),
                                        modifier = Modifier.testTag("snippet_tab_${lang.name.lowercase()}"),
                                    ) {
                                        Text(
                                            text = when (lang) {
                                                SnippetLang.CURL -> stringResource(R.string.api_tab_curl)
                                                SnippetLang.PYTHON -> stringResource(R.string.api_tab_python)
                                                SnippetLang.JS -> stringResource(R.string.api_tab_js)
                                            },
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    SelectionContainer {
                                        Text(
                                            text = snippet,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.5.sp,
                                            lineHeight = 17.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(start = 12.dp, end = 48.dp, top = 12.dp, bottom = 12.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(snippet))
                                            copiedSnippet = true
                                        },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .testTag("copy_snippet_button"),
                                    ) {
                                        Icon(
                                            imageVector = if (copiedSnippet) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                            contentDescription = stringResource(
                                                if (copiedSnippet) R.string.action_copied else R.string.action_copy
                                            ),
                                            tint = if (copiedSnippet) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Live API Tester
                item(key = "tester_section") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.api_tester_section),
                                style = MaterialTheme.typography.titleMedium,
                            )

                            OutlinedTextField(
                                value = testKeyInput,
                                onValueChange = { testKeyInput = it },
                                label = { Text(stringResource(R.string.api_tester_key_hint)) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("api_test_key_input"),
                            )
                            OutlinedTextField(
                                value = testPromptInput,
                                onValueChange = { testPromptInput = it },
                                label = { Text(stringResource(R.string.api_tester_prompt_hint)) },
                                maxLines = 3,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("api_test_prompt_input"),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = onTestHealth,
                                    enabled = serverState.isRunning && !isTesting,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(0.44f)
                                        .testTag("test_health_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.api_test_health),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Button(
                                    onClick = { onTestGenerate(testKeyInput.trim(), testPromptInput.trim()) },
                                    enabled = serverState.isRunning && !isTesting && testPromptInput.isNotBlank(),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(0.56f)
                                        .testTag("test_generate_button"),
                                ) {
                                    if (isTesting) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Outlined.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Testar geração",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            if (testResult != null) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "HTTP ${testResult.statusCode}",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (testResult.isSuccess) MaterialTheme.colorScheme.secondary
                                                    else MaterialTheme.colorScheme.error,
                                                ),
                                            )
                                            Text(
                                                text = "${testResult.latencyMs} ms",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        SelectionContainer {
                                            Text(
                                                text = testResult.responseBody,
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 11.sp,
                                                lineHeight = 16.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4b. External Tool, Webhook & IoT Connectors
                item(key = "tool_connectors_section") {
                    ToolConnectorsSection(
                        connectors = toolConnectors,
                        onSaveConnector = onSaveToolConnector,
                        onDeleteConnector = onDeleteToolConnector,
                        onRequestTest = onRequestToolTest,
                    )
                }

                // 5. Request Logs
                item(key = "logs_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.api_logs_section),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (requestLogs.isNotEmpty()) {
                            TextButton(
                                onClick = onClearLogs,
                                modifier = Modifier.testTag("clear_api_logs_button"),
                            ) {
                                Text(stringResource(R.string.action_clear))
                            }
                        }
                    }
                }

                if (requestLogs.isEmpty()) {
                    item(key = "logs_empty") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.api_logs_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    items(requestLogs, key = { "log_${it.id}" }) { log ->
                        RequestLogRow(log = log)
                    }
                }
            }
        }
    }

    // Create Key Dialog
    if (showCreateKeyDialog) {
        var keyName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateKeyDialog = false },
            title = { Text(stringResource(R.string.api_new_key_title)) },
            text = {
                OutlinedTextField(
                    value = keyName,
                    onValueChange = { keyName = it },
                    placeholder = { Text(stringResource(R.string.api_new_key_name_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_api_key_name_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateKey(keyName.trim().ifEmpty { "Chave local" })
                        showCreateKeyDialog = false
                    },
                    modifier = Modifier.testTag("confirm_create_api_key_button"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateKeyDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    // One-Time Key Reveal Dialog
    if (!newlyCreatedKeyPlaintext.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = onDismissNewKey,
            title = { Text(stringResource(R.string.api_key_created_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.api_key_created_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        SelectionContainer {
                            Text(
                                text = newlyCreatedKeyPlaintext,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(newlyCreatedKeyPlaintext))
                        onDismissNewKey()
                    },
                    modifier = Modifier.testTag("copy_new_api_key_button"),
                ) {
                    Text(stringResource(R.string.action_copy))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissNewKey) {
                    Text(stringResource(R.string.action_dismiss))
                }
            },
        )
    }

    // Port Configuration Dialog
    if (showPortDialog) {
        var portInput by remember { mutableStateOf(serverState.port.toString()) }
        val parsedPort = portInput.toIntOrNull()
        val isPortValid = parsedPort != null && parsedPort in 1024..65535
        AlertDialog(
            onDismissRequest = { showPortDialog = false },
            title = { Text(stringResource(R.string.api_port_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = portInput,
                    onValueChange = { if (it.length <= 5) portInput = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.api_port_dialog_hint)) },
                    singleLine = true,
                    isError = !isPortValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("api_port_input"),
                )
            },
            confirmButton = {
                Button(
                    enabled = isPortValid,
                    onClick = {
                        if (parsedPort != null) onChangePort(parsedPort)
                        showPortDialog = false
                    },
                    modifier = Modifier.testTag("confirm_api_port_button"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPortDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun ServerStatusCard(
    serverState: ApiServerState,
    copiedUrl: Boolean,
    onCopyUrl: () -> Unit,
    onToggleLan: (Boolean) -> Unit,
    onEditPort: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (serverState.isRunning) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.outline
                            ),
                    )
                    Column {
                        Text(
                            text = stringResource(
                                if (serverState.isRunning) R.string.api_server_running
                                else R.string.api_server_stopped
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (serverState.allowLan) stringResource(R.string.api_scope_lan)
                            else stringResource(R.string.api_scope_loopback),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (serverState.isRunning) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text(
                        text = stringResource(
                            if (serverState.isRunning) R.string.api_badge_always_on
                            else R.string.api_badge_starting
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = if (serverState.isRunning) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // Live Endpoint URL Bar
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = serverState.baseUrl,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onEditPort,
                        modifier = Modifier.testTag("edit_api_port_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.api_port_dialog_title),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onCopyUrl,
                        modifier = Modifier.testTag("copy_api_url_button"),
                    ) {
                        Icon(
                            imageVector = if (copiedUrl) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(
                                if (copiedUrl) R.string.action_copied else R.string.action_copy
                            ),
                            tint = if (copiedUrl) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Optional Wi-Fi LAN Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Wifi,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.api_scope_lan),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.api_scope_lan_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = serverState.allowLan,
                    onCheckedChange = onToggleLan,
                    modifier = Modifier.testTag("api_lan_switch"),
                )
            }

            if (!serverState.errorMessage.isNullOrBlank()) {
                Text(
                    text = serverState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ApiKeyRowCard(
    apiKey: ApiKeyEntity,
    onRevoke: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Key,
                contentDescription = null,
                tint = if (apiKey.isRevoked) MaterialTheme.colorScheme.outline
                else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = apiKey.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (apiKey.isRevoked) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = apiKey.keyPrefix,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (apiKey.isRevoked) stringResource(R.string.api_key_revoked)
                        else stringResource(R.string.api_key_active_requests, apiKey.requestCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (apiKey.isRevoked) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!apiKey.isRevoked) {
                IconButton(
                    onClick = onRevoke,
                    modifier = Modifier.testTag("revoke_api_key_${apiKey.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Block,
                        contentDescription = stringResource(R.string.api_key_revoke),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_api_key_${apiKey.id}"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun EndpointBadgeRow(method: String, path: String, description: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = if (method == "POST") MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Text(
                text = method,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = if (method == "POST") MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = path,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RequestLogRow(log: ApiRequestLogEntity) {
    val timeLabel = remember(log.createdAt) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.createdAt))
    }
    val statusColor = when {
        log.statusCode in 200..299 -> MaterialTheme.colorScheme.secondary
        log.statusCode in 400..499 -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = log.statusCode.toString(),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${log.method} ${log.path}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaParts = listOfNotNull(
                    timeLabel,
                    log.keyPrefix,
                    log.modality,
                ).joinToString(" · ")
                Text(
                    text = metaParts,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "${log.durationMs}ms",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun buildCodeSnippet(lang: SnippetLang, baseUrl: String, apiKey: String): String =
    when (lang) {
        SnippetLang.CURL -> """
            curl -X POST "$baseUrl/v1/generate" \
              -H "Authorization: Bearer $apiKey" \
              -H "Content-Type: application/json" \
              -d '{"prompt":"Crie uma animação solar interativa"}'
        """.trimIndent()

        SnippetLang.PYTHON -> """
            import requests

            res = requests.post(
                "$baseUrl/v1/generate",
                headers={"Authorization": "Bearer $apiKey"},
                json={"prompt": "Traduza para inglês: Bom dia!"}
            )
            print(res.json())
        """.trimIndent()

        SnippetLang.JS -> """
            const res = await fetch("$baseUrl/v1/generate", {
              method: "POST",
              headers: {
                "Authorization": "Bearer $apiKey",
                "Content-Type": "application/json",
              },
              body: JSON.stringify({
                prompt: "Crie um app de notas interativo"
              }),
            });
            console.log(await res.json());
        """.trimIndent()
    }
