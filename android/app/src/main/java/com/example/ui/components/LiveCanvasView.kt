package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.ViewStream
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.audio.AudioPlaybackState
import com.example.data.ArtifactEntity
import com.example.data.ArtifactType
import com.example.ui.InspectorTab
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val SANDBOX_BASE_URL = "https://omnicria.local/"
private const val RUNTIME_ERR_PREFIX = "[OMNICRIA_RUNTIME_ERR]"

private val RUNTIME_TELEMETRY_SCRIPT = """
<script>
(function(){
  if (window.__omnicriaTelemetryInstalled) return;
  window.__omnicriaTelemetryInstalled = true;
  var sent = 0;
  function report(msg){
    if (sent >= 5) return;
    sent++;
    try { console.error("$RUNTIME_ERR_PREFIX " + String(msg || "Erro desconhecido").slice(0, 320)); } catch(_){}
  }
  window.addEventListener("error", function(ev){
    var loc = (ev && ev.lineno) ? (" (L" + ev.lineno + ")") : "";
    report((ev && ev.message ? ev.message : "Erro de execução") + loc);
  });
  window.addEventListener("unhandledrejection", function(ev){
    var r = ev && ev.reason;
    report("Promise rejeitada: " + (r && r.message ? r.message : String(r)));
  });
})();
</script>
""".trimIndent()

enum class CanvasViewportMode {
    FLUID,
    MOBILE,
    DESKTOP,
}

private fun injectRuntimeTelemetry(html: String): String {
    if (html.isBlank()) return html
    if (html.contains("__omnicriaTelemetryInstalled")) return html
    val headIdx = html.indexOf("<head", ignoreCase = true)
    if (headIdx >= 0) {
        val closeAngle = html.indexOf('>', headIdx)
        if (closeAngle > headIdx) {
            return html.substring(0, closeAngle + 1) + "\n" + RUNTIME_TELEMETRY_SCRIPT + "\n" + html.substring(closeAngle + 1)
        }
    }
    return RUNTIME_TELEMETRY_SCRIPT + "\n" + html
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SandboxedHtmlCanvas(
    html: String,
    reloadKey: Int,
    viewportMode: CanvasViewportMode = CanvasViewportMode.FLUID,
    onRuntimeError: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val lastLoadedKey = remember { mutableStateOf<Pair<String, Int>?>(null) }
    val instrumentedHtml = remember(html) { injectRuntimeTelemetry(html) }

    val frameContent: @Composable () -> Unit = {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(AndroidColor.WHITE)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        mediaPlaybackRequiresUserGesture = false
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        builtInZoomControls = false
                        displayZoomControls = false
                        setSupportZoom(false)
                        cacheMode = WebSettings.LOAD_NO_CACHE
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            val msg = consoleMessage?.message().orEmpty()
                            val level = consoleMessage?.messageLevel()
                            if (msg.startsWith(RUNTIME_ERR_PREFIX)) {
                                onRuntimeError?.invoke(msg.removePrefix(RUNTIME_ERR_PREFIX).trim())
                            } else if (level == ConsoleMessage.MessageLevel.ERROR && msg.isNotBlank()) {
                                val line = consoleMessage.lineNumber().takeIf { it > 0 }?.let { " (L$it)" }.orEmpty()
                                onRuntimeError?.invoke("${msg.take(280)}$line")
                            }
                            return super.onConsoleMessage(consoleMessage)
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            // Keep execution strictly inside the sandboxed canvas.
                            return true
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: android.webkit.RenderProcessGoneDetail?,
                        ): Boolean {
                            // Prevent WebView renderer crash/OOM from killing the entire host app process.
                            onRuntimeError?.invoke("O motor visual foi reiniciado para liberar memória. Toque em recarregar se precisar.")
                            return true
                        }
                    }
                }
            },
            update = { webView ->
                webView.settings.userAgentString = if (viewportMode == CanvasViewportMode.DESKTOP) {
                    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                } else {
                    null
                }
                val currentPair = instrumentedHtml to reloadKey
                if (lastLoadedKey.value != currentPair) {
                    lastLoadedKey.value = currentPair
                    webView.loadDataWithBaseURL(
                        SANDBOX_BASE_URL,
                        instrumentedHtml,
                        "text/html",
                        "UTF-8",
                        null,
                    )
                }
            },
            onRelease = { webView ->
                runCatching {
                    webView.stopLoading()
                    webView.onPause()
                    webView.loadUrl("about:blank")
                    webView.clearHistory()
                    webView.removeAllViews()
                    webView.destroy()
                }
            },
        )
    }

    when (viewportMode) {
        CanvasViewportMode.FLUID -> Box(modifier = modifier) { frameContent() }
        CanvasViewportMode.MOBILE -> Box(
            modifier = modifier
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .widthIn(max = 390.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(),
            ) {
                frameContent()
            }
        }
        CanvasViewportMode.DESKTOP -> Box(
            modifier = modifier
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxSize(),
            ) {
                frameContent()
            }
        }
    }
}

@Composable
fun CanvasViewportSelectorBar(
    viewportMode: CanvasViewportMode,
    onViewportSelected: (CanvasViewportMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val items = listOf(
            Triple(CanvasViewportMode.FLUID, Icons.Outlined.ViewStream, R.string.viewport_fluid),
            Triple(CanvasViewportMode.MOBILE, Icons.Outlined.Smartphone, R.string.viewport_mobile),
            Triple(CanvasViewportMode.DESKTOP, Icons.Outlined.DesktopWindows, R.string.viewport_desktop),
        )
        items.forEach { (mode, icon, labelRes) ->
            val selected = viewportMode == mode
            IconButton(
                onClick = { onViewportSelected(mode) },
                modifier = Modifier.testTag("viewport_${mode.name.lowercase()}_button"),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = stringResource(labelRes),
                    tint = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
fun RuntimeDiagnosticsBanner(
    errors: List<String>,
    isRepairing: Boolean,
    onAutoRepair: ((String) -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(visible = errors.isNotEmpty()) {
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
            modifier = modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.diagnostics_error_title),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = errors.lastOrNull().orEmpty(),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onAutoRepair != null) {
                    FilledTonalButton(
                        onClick = { onAutoRepair(errors.distinct().joinToString("\n")) },
                        enabled = !isRepairing,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("canvas_auto_repair_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoFixHigh,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.diagnostics_auto_repair),
                            fontSize = 11.sp,
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("dismiss_diagnostics_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_dismiss),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun ArtifactInspectorPane(
    artifact: ArtifactEntity?,
    inspectorTab: InspectorTab,
    isFullscreen: Boolean,
    audioState: AudioPlaybackState,
    onTabSelected: (InspectorTab) -> Unit,
    onToggleFullscreen: () -> Unit,
    onClose: (() -> Unit)?,
    onShare: (ArtifactEntity) -> Unit,
    onToggleAudio: (String) -> Unit,
    onSeekAudio: (Int) -> Unit,
    isRepairingCanvas: Boolean = false,
    onAutoRepairCanvas: ((ArtifactEntity, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var reloadKey by remember(artifact?.id) { mutableIntStateOf(0) }
    var copied by remember(artifact?.id) { mutableStateOf(false) }
    var viewportMode by remember(artifact?.id) { mutableStateOf(CanvasViewportMode.FLUID) }
    val runtimeErrors = remember(artifact?.id, artifact?.sourceCode, reloadKey) { mutableStateListOf<String>() }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        if (artifact == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(36.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.inspector_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.inspector_empty_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Surface
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isFullscreen) Modifier.statusBarsPadding().navigationBarsPadding()
                    else Modifier
                ),
        ) {
            // Minimalist Inspector Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = artifact.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when (artifact.type) {
                            ArtifactType.CANVAS -> stringResource(R.string.artifact_label_canvas)
                            ArtifactType.IMAGE -> stringResource(R.string.artifact_label_image)
                            ArtifactType.AUDIO -> stringResource(R.string.artifact_label_audio)
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (artifact.type == ArtifactType.CANVAS) {
                    IconButton(
                        onClick = { reloadKey++ },
                        modifier = Modifier.testTag("canvas_reload_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.action_reload),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(artifact.sourceCode.orEmpty()))
                            copied = true
                        },
                        modifier = Modifier.testTag("canvas_copy_code_button"),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(
                                if (copied) R.string.action_copied else R.string.action_copy
                            ),
                            tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                IconButton(
                    onClick = { onShare(artifact) },
                    modifier = Modifier.testTag("artifact_share_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = stringResource(R.string.action_share),
                        modifier = Modifier.size(20.dp),
                    )
                }

                if (!isFullscreen && artifact.type != ArtifactType.AUDIO) {
                    IconButton(
                        onClick = onToggleFullscreen,
                        modifier = Modifier.testTag("canvas_fullscreen_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fullscreen,
                            contentDescription = stringResource(R.string.action_fullscreen),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                if (onClose != null) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("inspector_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.action_exit_fullscreen),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            if (artifact.type == ArtifactType.CANVAS) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                        SegmentedButton(
                            selected = inspectorTab == InspectorTab.LIVE,
                            onClick = { onTabSelected(InspectorTab.LIVE) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            icon = {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.testTag("inspector_tab_live"),
                        ) {
                            Text(stringResource(R.string.tab_live))
                        }
                        SegmentedButton(
                            selected = inspectorTab == InspectorTab.CODE,
                            onClick = { onTabSelected(InspectorTab.CODE) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            icon = {
                                Icon(
                                    imageVector = Icons.Outlined.Code,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.testTag("inspector_tab_code"),
                        ) {
                            Text(stringResource(R.string.tab_code))
                        }
                    }

                    if (inspectorTab == InspectorTab.LIVE) {
                        CanvasViewportSelectorBar(
                            viewportMode = viewportMode,
                            onViewportSelected = { viewportMode = it },
                        )
                    }
                }

                RuntimeDiagnosticsBanner(
                    errors = runtimeErrors,
                    isRepairing = isRepairingCanvas,
                    onAutoRepair = onAutoRepairCanvas?.let { handler ->
                        { errReport -> handler(artifact, errReport) }
                    },
                    onDismiss = { runtimeErrors.clear() },
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Artifact Viewport
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (artifact.type) {
                    ArtifactType.CANVAS -> {
                        val html = artifact.sourceCode.orEmpty()
                        AnimatedContent(
                            targetState = inspectorTab,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "inspector_tab_transition",
                        ) { tab ->
                            if (tab == InspectorTab.LIVE) {
                                SandboxedHtmlCanvas(
                                    html = html,
                                    reloadKey = reloadKey,
                                    viewportMode = viewportMode,
                                    onRuntimeError = { err ->
                                        if (runtimeErrors.size < 6 && err !in runtimeErrors) {
                                            runtimeErrors.add(err)
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = html,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState())
                                                .horizontalScroll(rememberScrollState())
                                                .padding(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    ArtifactType.IMAGE -> {
                        val bitmap by produceState<android.graphics.Bitmap?>(
                            initialValue = null,
                            key1 = artifact.filePath,
                        ) {
                            val path = artifact.filePath ?: return@produceState
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    val file = java.io.File(path)
                                    if (!file.exists()) return@runCatching null
                                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    android.graphics.BitmapFactory.decodeFile(path, bounds)
                                    val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                                    if (maxSide <= 0) return@runCatching null
                                    var sample = 1
                                    while (maxSide / sample > 2048) sample *= 2
                                    android.graphics.BitmapFactory.decodeFile(
                                        path,
                                        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
                                    )
                                }.getOrNull()
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val loaded = bitmap
                            if (loaded != null) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Image(
                                        bitmap = loaded.asImageBitmap(),
                                        contentDescription = artifact.title,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }

                    ArtifactType.AUDIO -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AudioArtifactCard(
                                artifact = artifact,
                                audioState = audioState,
                                onTogglePlay = onToggleAudio,
                                onSeek = onSeekAudio,
                                onShare = onShare,
                            )
                        }
                    }

                    else -> Unit
                }
            }
        }
    }
}
