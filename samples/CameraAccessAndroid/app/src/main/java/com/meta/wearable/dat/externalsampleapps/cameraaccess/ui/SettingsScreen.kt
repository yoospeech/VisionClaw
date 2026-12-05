package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.LiteRtModelStore
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.PhononVoice
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var ttsDownload by remember { mutableStateOf<Job?>(null) }
    var ttsInstalled by remember { mutableStateOf(LiteRtModelStore.isTtsInstalled(context)) }
    var ttsStatus by remember { mutableStateOf(if (ttsInstalled) "Voice model installed" else "On-device voice model · 2.44 GB") }
    var qwenTtsEnabled by remember { mutableStateOf(SettingsManager.qwenTtsEnabled) }
    var phononTtsEnabled by remember { mutableStateOf(SettingsManager.phononTtsEnabled) }
    var phononLanguage by remember { mutableStateOf(SettingsManager.phononLanguage) }
    var selectPhononLanguage by remember { mutableStateOf(false) }
    var modelStatus by remember {
        mutableStateOf(if (LiteRtModelStore.modelFile(context).isFile) "Model installed" else "Gemma 4 E2B IT · 2.59 GB")
    }
    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            modelStatus = "Copying model…"
            scope.launch {
                try {
                    LiteRtModelStore.importModel(context, uri)
                    modelStatus = "Model installed"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    modelStatus = e.message ?: "Could not import the model"
                } finally {
                    importing = false
                }
            }
        }
    }
    var systemPrompt by remember { mutableStateOf(SettingsManager.geminiSystemPrompt) }
    var googleSearchApiKey by remember { mutableStateOf(SettingsManager.googleSearchApiKey) }
    var openClawHost by remember { mutableStateOf(SettingsManager.openClawHost) }
    var openClawPort by remember { mutableStateOf(SettingsManager.openClawPort.toString()) }
    var openClawHookToken by remember { mutableStateOf(SettingsManager.openClawHookToken) }
    var openClawGatewayToken by remember { mutableStateOf(SettingsManager.openClawGatewayToken) }
    var webrtcSignalingURL by remember { mutableStateOf(SettingsManager.webrtcSignalingURL) }
    var videoStreamingEnabled by remember { mutableStateOf(SettingsManager.videoStreamingEnabled) }
    var proactiveNotificationsEnabled by remember { mutableStateOf(SettingsManager.proactiveNotificationsEnabled) }
    var showResetDialog by remember { mutableStateOf(false) }

    fun save() {
        SettingsManager.geminiSystemPrompt = systemPrompt.trim()
        SettingsManager.googleSearchApiKey = googleSearchApiKey.trim()
        SettingsManager.qwenTtsEnabled = qwenTtsEnabled
        SettingsManager.phononTtsEnabled = phononTtsEnabled
        SettingsManager.phononLanguage = phononLanguage
        SettingsManager.openClawHost = openClawHost.trim()
        openClawPort.trim().toIntOrNull()?.let { SettingsManager.openClawPort = it }
        SettingsManager.openClawHookToken = openClawHookToken.trim()
        SettingsManager.openClawGatewayToken = openClawGatewayToken.trim()
        SettingsManager.webrtcSignalingURL = webrtcSignalingURL.trim()
        SettingsManager.videoStreamingEnabled = videoStreamingEnabled
        SettingsManager.proactiveNotificationsEnabled = proactiveNotificationsEnabled
    }

    fun reload() {
        systemPrompt = SettingsManager.geminiSystemPrompt
        googleSearchApiKey = SettingsManager.googleSearchApiKey
        qwenTtsEnabled = SettingsManager.qwenTtsEnabled
        phononTtsEnabled = SettingsManager.phononTtsEnabled
        phononLanguage = SettingsManager.phononLanguage
        openClawHost = SettingsManager.openClawHost
        openClawPort = SettingsManager.openClawPort.toString()
        openClawHookToken = SettingsManager.openClawHookToken
        openClawGatewayToken = SettingsManager.openClawGatewayToken
        webrtcSignalingURL = SettingsManager.webrtcSignalingURL
        videoStreamingEnabled = SettingsManager.videoStreamingEnabled
        proactiveNotificationsEnabled = SettingsManager.proactiveNotificationsEnabled
    }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = {
                    save()
                    onBack()
                }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionHeader("LiteRT-LM")
            Row {
                TextButton(
                    enabled = !importing && ttsDownload == null && modelStatus != "Model installed",
                    onClick = {
                        importing = true
                        scope.launch {
                            try {
                                LiteRtModelStore.ensureModel(context) { percent ->
                                    scope.launch { if (importing) modelStatus = "Downloading Gemma ${percent}%" }
                                }
                                modelStatus = "Model installed"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                modelStatus = e.message ?: "Could not download the model"
                            } finally {
                                importing = false
                            }
                        }
                    },
                ) {
                    Text("Download model")
                }
                TextButton(
                    onClick = { pickModel.launch(arrayOf("*/*")) },
                    enabled = !importing && ttsDownload == null,
                ) {
                    Text("Import model")
                }
            }
            Text(modelStatus, style = MaterialTheme.typography.bodySmall)

            SectionHeader("Qwen3-TTS")
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Use Qwen3-TTS", modifier = Modifier.weight(1f))
                Switch(checked = qwenTtsEnabled, onCheckedChange = { qwenTtsEnabled = it })
            }
            Text(ttsStatus, style = MaterialTheme.typography.bodySmall)
            if (ttsDownload != null) {
                TextButton(onClick = { ttsDownload?.cancel() }) { Text("Cancel voice download") }
            } else if (!ttsInstalled) {
                TextButton(enabled = !importing, onClick = {
                    ttsStatus = "Downloading Qwen3-TTS 0%"
                    ttsDownload = scope.launch {
                        try {
                            LiteRtModelStore.ensureTtsModel(context) { percent ->
                                scope.launch { if (ttsDownload != null) ttsStatus = "Downloading Qwen3-TTS ${percent}%" }
                            }
                            ttsInstalled = true
                            ttsStatus = "Voice model installed"
                        } catch (error: CancellationException) {
                            ttsStatus = "Voice download canceled"
                            throw error
                        } catch (error: Exception) {
                            ttsStatus = error.message ?: "Could not download Qwen3-TTS"
                        } finally {
                            ttsDownload = null
                        }
                    }
                }) { Text("Download voice model") }
            }

            SectionHeader("Phonon 40M Multilingual")
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Prefer Phonon for supported languages", modifier = Modifier.weight(1f))
                Switch(checked = phononTtsEnabled, onCheckedChange = { phononTtsEnabled = it })
            }
            if (phononTtsEnabled) {
                Text(
                    if (PhononVoice.isInstalled(context)) "Import the multilingual checkpoint in the Phonon TTS app."
                    else "Install the Gradium Android TTS engine and import the multilingual checkpoint.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Box {
                    TextButton(onClick = { selectPhononLanguage = true }) {
                        Text("Fallback language · ${PhononVoice.languages[phononLanguage] ?: "English"}")
                    }
                    DropdownMenu(expanded = selectPhononLanguage, onDismissRequest = { selectPhononLanguage = false }) {
                        PhononVoice.languages.forEach { (code, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = {
                                phononLanguage = code
                                selectPhononLanguage = false
                            })
                        }
                    }
                }
                Row {
                    TextButton(onClick = { links.openUri("https://github.com/gradium-ai/xn-ptts/tree/main/android/tts-engine") }) {
                        Text("Engine setup")
                    }
                    TextButton(onClick = { links.openUri("https://huggingface.co/gradium/phonon-40m-multilingual") }) {
                        Text("Phonon model")
                    }
                }
            }

            SectionHeader("System Prompt")
            OutlinedTextField(
                value = systemPrompt,
                onValueChange = { systemPrompt = it },
                label = { Text("System prompt") },
                modifier = Modifier.fillMaxWidth().height(200.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )

            SectionHeader("Google Search")
            OutlinedTextField(
                value = googleSearchApiKey,
                onValueChange = { googleSearchApiKey = it },
                label = { Text("Gemini API key") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                supportingText = { Text("Sends the search query and, for nearby searches, the neighborhood to Google.") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            // OpenClaw section
            SectionHeader("OpenClaw")
            MonoTextField(
                value = openClawHost,
                onValueChange = { openClawHost = it },
                label = "Host",
                placeholder = "http://your-mac.local",
                keyboardType = KeyboardType.Uri,
            )
            MonoTextField(
                value = openClawPort,
                onValueChange = { openClawPort = it },
                label = "Port",
                placeholder = "18789",
                keyboardType = KeyboardType.Number,
            )
            MonoTextField(
                value = openClawHookToken,
                onValueChange = { openClawHookToken = it },
                label = "Hook Token",
                placeholder = "Hook token",
            )
            MonoTextField(
                value = openClawGatewayToken,
                onValueChange = { openClawGatewayToken = it },
                label = "Gateway Token",
                placeholder = "Gateway auth token",
            )

            // WebRTC section
            SectionHeader("WebRTC")
            MonoTextField(
                value = webrtcSignalingURL,
                onValueChange = { webrtcSignalingURL = it },
                label = "Signaling URL",
                placeholder = "wss://your-server.example.com",
                keyboardType = KeyboardType.Uri,
            )

            // Video
            SectionHeader("Video")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Column {
                    Text("Video Streaming", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Disable to save battery. Audio remains active.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = videoStreamingEnabled,
                    onCheckedChange = { videoStreamingEnabled = it },
                )
            }

            // Notifications
            SectionHeader("Notifications")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Column {
                    Text("Proactive Notifications", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Receive updates from OpenClaw spoken through glasses.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = proactiveNotificationsEnabled,
                    onCheckedChange = { proactiveNotificationsEnabled = it },
                )
            }

            // Reset
            TextButton(onClick = { showResetDialog = true }) {
                Text("Reset to Defaults", color = MaterialTheme.colorScheme.error)
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Settings") },
            text = { Text("This will reset all settings to the values built into the app.") },
            confirmButton = {
                TextButton(onClick = {
                    SettingsManager.resetAll()
                    reload()
                    showResetDialog = false
                }) {
                    Text("Reset", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun MonoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}
