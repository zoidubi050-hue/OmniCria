package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.CustomAiConfig
import com.example.ai.CustomApiPreset
import com.example.ai.CustomConnectionTestResult

@Composable
fun CustomAiProviderCard(
    currentConfig: CustomAiConfig,
    testResult: CustomConnectionTestResult?,
    isTesting: Boolean,
    onSaveConfig: (CustomAiConfig) -> Unit,
    onClearConfig: () -> Unit,
    onTestConnection: (CustomAiConfig) -> Unit,
    onClearTestResult: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var baseUrl by remember(currentConfig.baseUrl) { mutableStateOf(currentConfig.baseUrl) }
    var model by remember(currentConfig.model) { mutableStateOf(currentConfig.model) }
    var apiKey by remember(currentConfig.apiKey) { mutableStateOf(currentConfig.apiKey) }
    var imageModel by remember(currentConfig.imageModel) { mutableStateOf(currentConfig.imageModel) }
    var headerName by remember(currentConfig.customHeaderName) { mutableStateOf(currentConfig.customHeaderName) }
    var headerValue by remember(currentConfig.customHeaderValue) { mutableStateOf(currentConfig.customHeaderValue) }
    var showApiKey by remember { mutableStateOf(false) }
    var showAdvancedHeader by remember {
        mutableStateOf(currentConfig.customHeaderName.isNotBlank() || currentConfig.customHeaderValue.isNotBlank())
    }

    val draftConfig = CustomAiConfig(
        baseUrl = baseUrl,
        model = model,
        apiKey = apiKey,
        imageModel = imageModel,
        customHeaderName = headerName,
        customHeaderValue = headerValue,
    )

    LaunchedEffect(baseUrl, model, apiKey, headerName, headerValue) {
        if (testResult != null) {
            onClearTestResult()
        }
    }

    val isConfigured = currentConfig.isCustomConfigured

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isConfigured) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header — always-on system card, zero enable/disable toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Hub,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.custom_ai_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (isConfigured) {
                            currentConfig.displaySummary
                        } else {
                            stringResource(R.string.custom_ai_subtitle_default)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isConfigured) {
                    TextButton(
                        onClick = onClearConfig,
                        modifier = Modifier.testTag("custom_ai_clear_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.custom_ai_clear_button),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Quick-fill presets
            Text(
                text = stringResource(R.string.custom_ai_preset_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CustomApiPreset.ALL.forEach { preset ->
                    val isSelected = preset.baseUrl.isNotBlank() &&
                        baseUrl.trim().equals(preset.baseUrl, ignoreCase = true)
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            if (preset.baseUrl.isNotBlank()) {
                                baseUrl = preset.baseUrl
                                model = preset.defaultModel
                                if (preset.defaultImageModel.isNotBlank()) {
                                    imageModel = preset.defaultImageModel
                                }
                            } else {
                                baseUrl = ""
                                model = ""
                                imageModel = ""
                            }
                        },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("custom_ai_preset_${preset.id}"),
                    )
                }
            }

            // Base URL
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text(stringResource(R.string.custom_ai_base_url_label)) },
                placeholder = { Text(stringResource(R.string.custom_ai_base_url_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_ai_base_url_input"),
            )

            // Model Name
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text(stringResource(R.string.custom_ai_model_label)) },
                placeholder = { Text(stringResource(R.string.custom_ai_model_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_ai_model_input"),
            )

            // Optional API Key
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text(stringResource(R.string.custom_ai_key_label)) },
                singleLine = true,
                visualTransformation = if (showApiKey) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(
                        onClick = { showApiKey = !showApiKey },
                        modifier = Modifier.testTag("custom_ai_toggle_key_visibility"),
                    ) {
                        Icon(
                            imageVector = if (showApiKey) {
                                Icons.Outlined.VisibilityOff
                            } else {
                                Icons.Outlined.Visibility
                            },
                            contentDescription = if (showApiKey) "Ocultar chave" else "Mostrar chave",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_ai_key_input"),
            )

            // Optional Image Model
            OutlinedTextField(
                value = imageModel,
                onValueChange = { imageModel = it },
                label = { Text(stringResource(R.string.custom_ai_image_model_label)) },
                placeholder = { Text("ex.: gpt-image-1") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_ai_image_model_input"),
            )

            // Collapsible Custom Header
            TextButton(
                onClick = { showAdvancedHeader = !showAdvancedHeader },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                modifier = Modifier.testTag("custom_ai_advanced_header_toggle"),
            ) {
                Text(
                    text = stringResource(R.string.custom_ai_advanced_toggle),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = if (showAdvancedHeader) {
                        Icons.Outlined.ExpandLess
                    } else {
                        Icons.Outlined.ExpandMore
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(visible = showAdvancedHeader) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = headerName,
                        onValueChange = { headerName = it },
                        label = { Text(stringResource(R.string.custom_ai_header_name_label)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_ai_header_name_input"),
                    )
                    OutlinedTextField(
                        value = headerValue,
                        onValueChange = { headerValue = it },
                        label = { Text(stringResource(R.string.custom_ai_header_value_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_ai_header_value_input"),
                    )
                }
            }

            // Live connection diagnostic result
            if (testResult != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (testResult.success) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = if (testResult.success) {
                                Icons.Outlined.CheckCircle
                            } else {
                                Icons.Outlined.ErrorOutline
                            },
                            contentDescription = null,
                            tint = if (testResult.success) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (testResult.success) {
                                    "Conectado · HTTP ${testResult.statusCode ?: 200} · ${testResult.latencyMs}ms"
                                } else {
                                    "Falha na conexão · ${testResult.latencyMs}ms"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (testResult.success) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                            )
                            Text(
                                text = if (testResult.success) {
                                    testResult.replyPreview
                                } else {
                                    testResult.errorMessage
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (testResult.success) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                            )
                        }
                    }
                }
            }

            // Action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onTestConnection(draftConfig) },
                    enabled = !isTesting && baseUrl.isNotBlank() && model.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("custom_ai_test_button"),
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.custom_ai_test_button))
                }

                Button(
                    onClick = { onSaveConfig(draftConfig) },
                    enabled = baseUrl.isNotBlank() && model.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("custom_ai_save_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Save,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.custom_ai_save_button))
                }
            }

            // Security note
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(14.dp),
                )
                Text(
                    text = stringResource(R.string.custom_ai_security_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
