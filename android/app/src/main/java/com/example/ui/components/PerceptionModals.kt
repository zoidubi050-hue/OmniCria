package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceRecorderSheet(
    onDismiss: () -> Unit,
    onSubmitAudio: (File, String) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var targetLanguage by remember { mutableStateOf("Original") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var outputFile by remember { mutableStateOf<File?>(null) }
    val waveformBars = remember { mutableStateListOf<Float>().apply { repeat(18) { add(0.12f) } } }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (!granted) {
            errorText = "Permissão de microfone negada. Ative nas configurações do aparelho para gravar voz."
        }
    }

    fun stopAndRelease(deleteFile: Boolean): File? {
        val active = recorder
        recorder = null
        isRecording = false
        var stoppedCleanly = false
        try {
            active?.stop()
            stoppedCleanly = true
        } catch (_: Exception) {
        } finally {
            try {
                active?.release()
            } catch (_: Exception) {
            }
        }
        val f = outputFile
        if (deleteFile || (active != null && !stoppedCleanly)) {
            runCatching { f?.delete() }
            outputFile = null
            return null
        }
        if (f == null || !f.exists() || f.length() <= 100L) {
            runCatching { f?.delete() }
            outputFile = null
            return null
        }
        outputFile = null
        return f
    }

    fun startRecording() {
        errorText = null
        try {
            val file = File(context.cacheDir, "omnicria_voice_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(96_000)
            mr.setAudioSamplingRate(22_050)
            mr.setMaxDuration(60_000)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()
            outputFile = file
            recorder = mr
            elapsedSec = 0
            isRecording = true
        } catch (e: Exception) {
            errorText = "Não foi possível iniciar o microfone: ${e.localizedMessage ?: "erro"}"
            stopAndRelease(deleteFile = true)
        }
    }

    // Real-time amplitude visualizer + elapsed timer
    LaunchedEffect(isRecording) {
        var tickMs = 0
        while (isRecording && elapsedSec < 60) {
            delay(80L)
            tickMs += 80
            val amp = try {
                (recorder?.maxAmplitude ?: 0) / 32767f
            } catch (_: Exception) {
                0f
            }
            val level = sqrt(amp.coerceIn(0f, 1f)).coerceIn(0.10f, 1.0f)
            waveformBars.removeAt(0)
            waveformBars.add(level)
            if (tickMs >= 1000) {
                tickMs = 0
                elapsedSec++
            }
        }
        if (isRecording && elapsedSec >= 60) {
            stopAndRelease(deleteFile = false)?.let { file ->
                onSubmitAudio(file, targetLanguage)
                onDismiss()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (recorder != null) {
                stopAndRelease(deleteFile = true)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            stopAndRelease(deleteFile = true)
            onDismiss()
        },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Ouvir voz",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(
                    onClick = {
                        stopAndRelease(deleteFile = true)
                        onDismiss()
                    },
                    modifier = Modifier.testTag("voice_sheet_close_button"),
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "Fechar gravação")
                }
            }

            if (!hasPermission) {
                Text(
                    text = "Autorize o microfone para transcrever, traduzir fala e detectar o tom da voz em tempo real.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("request_mic_permission_button"),
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Permitir microfone")
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = if (isRecording) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier.size(68.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isRecording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                            contentDescription = if (isRecording) "Gravando áudio" else "Pronto para gravar",
                            tint = if (isRecording) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                // Live audio waveform bars driven by MediaRecorder.maxAmplitude
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    waveformBars.forEach { level ->
                        Box(
                            modifier = Modifier
                                .width(6.dp)
                                .height((level * 32f).dp.coerceAtLeast(4.dp))
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isRecording) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant
                                ),
                        )
                    }
                }

                Text(
                    text = if (isRecording) {
                        String.format("Gravando · %02d:%02d / 01:00", elapsedSec / 60, elapsedSec % 60)
                    } else {
                        "Toque em gravar e fale naturalmente"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Idioma da saída",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("Original", "Português", "Inglês", "Espanhol").forEach { lang ->
                            FilterChip(
                                selected = targetLanguage == lang,
                                onClick = { targetLanguage = lang },
                                label = { Text(lang) },
                                modifier = Modifier.testTag("voice_lang_${lang.lowercase()}"),
                            )
                        }
                    }
                }

                if (errorText != null) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            stopAndRelease(deleteFile = true)
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("voice_cancel_button"),
                    ) {
                        Text("Cancelar")
                    }
                    if (!isRecording) {
                        Button(
                            onClick = { startRecording() },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_start_button"),
                        ) {
                            Text("Gravar")
                        }
                    } else {
                        Button(
                            onClick = {
                                val file = stopAndRelease(deleteFile = false)
                                if (file != null) {
                                    onSubmitAudio(file, targetLanguage)
                                    onDismiss()
                                } else {
                                    errorText = "Gravação muito curta ou vazia. Tente gravar novamente."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_send_button"),
                        ) {
                            Text("Parar e enviar")
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraPerceptionSheet(
    onDismiss: () -> Unit,
    onSubmitCapture: (List<Bitmap>, String, String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var selectedMode by remember { mutableStateOf("Identificar") }
    var useFrontCamera by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var questionText by remember { mutableStateOf("") }
    var isCapturing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var isDisposed by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (!granted) {
            errorText = "Permissão de câmera negada. Ative nas configurações para analisar o ambiente."
        }
    }

    LaunchedEffect(useFrontCamera, previewViewRef, hasPermission) {
        val pv = previewViewRef ?: return@LaunchedEffect
        if (!hasPermission) return@LaunchedEffect
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (isDisposed) return@addListener
            try {
                val provider = future.get()
                if (isDisposed) return@addListener
                cameraProviderRef = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = pv.surfaceProvider
                }
                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                provider.unbindAll()
                val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview)
                activeCamera = cam
                torchEnabled = false
            } catch (e: Exception) {
                errorText = "Não consegui abrir esta câmera: ${e.localizedMessage ?: "indisponível"}"
            }
        }, ContextCompat.getMainExecutor(context))
    }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed = true
            try {
                cameraProviderRef?.unbindAll()
            } catch (_: Exception) {
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Visão da câmera",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasPermission && !useFrontCamera) {
                        IconButton(
                            onClick = {
                                val next = !torchEnabled
                                val applied = runCatching {
                                    activeCamera?.cameraControl?.enableTorch(next)
                                }.isSuccess
                                if (applied) torchEnabled = next
                            },
                            modifier = Modifier.testTag("camera_torch_button"),
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                                contentDescription = if (torchEnabled) "Desligar flash" else "Ligar flash",
                            )
                        }
                    }
                    if (hasPermission) {
                        IconButton(
                            onClick = { useFrontCamera = !useFrontCamera },
                            modifier = Modifier.testTag("camera_flip_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Cameraswitch,
                                contentDescription = "Alternar câmera frontal/traseira",
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("camera_sheet_close_button"),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Fechar câmera")
                    }
                }
            }

            if (!hasPermission) {
                Text(
                    text = "Autorize a câmera para identificar objetos, ler textos (OCR), analisar sequências curtas de vídeo ou ler expressões aparentes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("request_camera_permission_button"),
                ) {
                    Icon(Icons.Outlined.CameraAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Permitir câmera")
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    AndroidView(
                        modifier = Modifier.matchParentSize(),
                        factory = { ctx ->
                            PreviewView(ctx).also { previewViewRef = it }
                        },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("Identificar", "Ler texto", "Cena", "Expressão").forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = { Text(mode) },
                            modifier = Modifier.testTag("camera_mode_${mode.lowercase()}"),
                        )
                    }
                }

                OutlinedTextField(
                    value = questionText,
                    onValueChange = { questionText = it },
                    label = { Text("Pergunta opcional sobre a captura") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("camera_question_input"),
                )

                if (errorText != null) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Button(
                    enabled = !isCapturing,
                    onClick = {
                        val pv = previewViewRef ?: return@Button
                        isCapturing = true
                        errorText = null
                        scope.launch {
                            val frames = mutableListOf<Bitmap>()
                            val count = if (selectedMode == "Cena") 5 else 1
                            repeat(count) { idx ->
                                pv.bitmap?.let { frames.add(it) }
                                if (idx < count - 1) delay(420L)
                            }
                            isCapturing = false
                            if (frames.isNotEmpty()) {
                                onSubmitCapture(frames, selectedMode, questionText.trim())
                                onDismiss()
                            } else {
                                errorText = "Aguarde a imagem estabilizar e tente de novo."
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("camera_capture_button"),
                ) {
                    Icon(Icons.Outlined.CameraAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            isCapturing -> "Capturando quadros…"
                            selectedMode == "Cena" -> "Capturar 5 quadros e analisar"
                            else -> "Capturar e analisar"
                        }
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}
