package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.BuildConfig
import com.example.ai.configureAppCheck
import com.example.background.OmniCriaTaskCoordinator
import com.example.diagnostics.StartupDiagnostics
import com.example.ui.OmniCriaStudioScreen
import com.example.ui.OmniCriaViewModel
import com.example.ui.theme.OmniCriaTheme

private const val APPCHECK_SETUP_PREFS = "omnicria_appcheck_setup"
private const val APPCHECK_TOKEN_REGISTERED = "debug_token_registered_v2"
private const val FIREBASE_APPCHECK_URL =
    "https://console.firebase.google.com/project/gen-lang-client-0073218559/appcheck"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        StartupDiagnostics.recordPreviousProcessExit(this)
        StartupDiagnostics.markStartupStage(this, "activity_created")

        // Configure App Check before any UI, ViewModels, or Firebase AI operations.
        val appCheckDebugToken = runCatching {
            configureAppCheck(this, intent)
        }.onFailure {
            StartupDiagnostics.recordNonFatal("firebase_app_check_init", it)
        }.getOrNull()
        StartupDiagnostics.markStartupStage(this, "app_check_initialized")
        val tokenAlreadyRegistered = getSharedPreferences(
            APPCHECK_SETUP_PREFS,
            Context.MODE_PRIVATE,
        ).getBoolean(APPCHECK_TOKEN_REGISTERED, false)

        runCatching {
            OmniCriaTaskCoordinator.init(applicationContext)
        }.onFailure {
            StartupDiagnostics.recordNonFatal("background_coordinator_init", it)
        }
        runCatching {
            enableEdgeToEdge()
        }.onFailure {
            StartupDiagnostics.recordNonFatal("edge_to_edge_init", it)
        }
        StartupDiagnostics.markStartupStage(this, "pre_compose_ready")

        setContent {
            OmniCriaTheme(darkTheme = isSystemInDarkTheme()) {
                LaunchedEffect(Unit) {
                    StartupDiagnostics.markStartupStage(this@MainActivity, "compose_initialized")
                }
                val previousExitDiagnostic = remember {
                    StartupDiagnostics.lastAbnormalExit(this@MainActivity)
                }
                var showAppCheckSetup by remember {
                    mutableStateOf(
                        BuildConfig.DEBUG &&
                            (!tokenAlreadyRegistered || appCheckDebugToken.isNullOrBlank()),
                    )
                }

                val viewModel: OmniCriaViewModel = viewModel()
                OmniCriaStudioScreen(
                    viewModel = viewModel,
                    onOpenAppCheckSetup = { showAppCheckSetup = true },
                    showAppCheckSetupButton = BuildConfig.DEBUG,
                )

                val token = appCheckDebugToken
                if (showAppCheckSetup && BuildConfig.DEBUG) {
                    AlertDialog(
                        onDismissRequest = { showAppCheckSetup = false },
                        title = {
                            Text(
                                if (token.isNullOrBlank()) "Diagnóstico do OmniCria"
                                else "Configurar Firebase App Check",
                            )
                        },
                        text = {
                            Column(modifier = Modifier.padding(top = 4.dp)) {
                                if (!token.isNullOrBlank()) {
                                    Text(
                                        "Copie este token e registre-o no Firebase Console em " +
                                            "App Check > Apps > OmniCria > Gerenciar tokens de depuração.",
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text("Token de depuração deste dispositivo:")
                                    Spacer(modifier = Modifier.height(6.dp))
                                    SelectionContainer { Text(token) }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        "O token fica salvo neste aparelho e continua igual após atualizar o APK. " +
                                            "Você só precisará registrar outro depois de limpar os dados ou reinstalar o app.",
                                    )
                                } else {
                                    Text(
                                        "O token do Firebase App Check não ficou disponível nesta inicialização. " +
                                            "O painel continua acessível para mostrar o último encerramento detectado.",
                                    )
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                if (!previousExitDiagnostic.isNullOrBlank()) {
                                    Text("O Android detectou um encerramento anormal anterior:")
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(previousExitDiagnostic)
                                } else {
                                    Text("Nenhum encerramento anormal anterior foi identificado pelo Android.")
                                }
                            }
                        },
                        confirmButton = {
                            Column {
                                if (!token.isNullOrBlank()) {
                                    TextButton(
                                        onClick = {
                                            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE)
                                                as ClipboardManager
                                            clipboard.setPrimaryClip(
                                                ClipData.newPlainText(
                                                    "Firebase App Check debug token",
                                                    token,
                                                ),
                                            )
                                            Toast.makeText(
                                                this@MainActivity,
                                                "Token copiado",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        },
                                    ) {
                                        Text("Copiar token")
                                    }
                                    TextButton(
                                        onClick = {
                                            runCatching {
                                                startActivity(
                                                    Intent(
                                                        Intent.ACTION_VIEW,
                                                        Uri.parse(FIREBASE_APPCHECK_URL),
                                                    ),
                                                )
                                            }.onFailure {
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Não foi possível abrir o navegador.",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                    ) {
                                        Text("Abrir Firebase Console")
                                    }
                                    TextButton(
                                        onClick = {
                                            getSharedPreferences(
                                                APPCHECK_SETUP_PREFS,
                                                Context.MODE_PRIVATE,
                                            ).edit()
                                                .putBoolean(APPCHECK_TOKEN_REGISTERED, true)
                                                .apply()
                                            showAppCheckSetup = false
                                        },
                                    ) {
                                        Text("Já registrei")
                                    }
                                }

                                if (!previousExitDiagnostic.isNullOrBlank()) {
                                    TextButton(
                                        onClick = {
                                            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE)
                                                as ClipboardManager
                                            clipboard.setPrimaryClip(
                                                ClipData.newPlainText(
                                                    "OmniCria previous process exit",
                                                    previousExitDiagnostic,
                                                ),
                                            )
                                            Toast.makeText(
                                                this@MainActivity,
                                                "Diagnóstico copiado",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        },
                                    ) {
                                        Text("Copiar diagnóstico")
                                    }
                                }

                                TextButton(onClick = { showAppCheckSetup = false }) {
                                    Text("Fechar diagnóstico")
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAppCheckSetup = false }) {
                                Text("Agora não")
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        StartupDiagnostics.markStartupStage(this, "activity_started")
        OmniCriaTaskCoordinator.setAppInForeground(true)
    }

    override fun onStop() {
        StartupDiagnostics.markStartupStage(this, "activity_stopped")
        OmniCriaTaskCoordinator.setAppInForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        StartupDiagnostics.markStartupStage(this, "activity_destroyed")
        super.onDestroy()
    }
}
