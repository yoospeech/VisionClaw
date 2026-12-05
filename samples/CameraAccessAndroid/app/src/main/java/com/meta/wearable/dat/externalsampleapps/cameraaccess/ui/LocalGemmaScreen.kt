package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.localai.LocalGemmaViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.CaptureSource
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.StreamViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel

@Composable
fun LocalGemmaScreen(wearables: WearablesViewModel, glasses: Boolean, onSettings: () -> Unit) {
    val activity = LocalActivity.current as ComponentActivity
    val context = LocalContext.current
    val stream: StreamViewModel = viewModel(factory = StreamViewModel.Factory(activity.application, wearables))
    val ai: LocalGemmaViewModel = viewModel()
    val camera by stream.uiState.collectAsStateWithLifecycle()
    val state by ai.state.collectAsStateWithLifecycle()
    var prompt by remember { mutableStateOf("") }
    var useImage by remember { mutableStateOf(true) }
    var cameraGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { cameraGranted = it }
    val currentFrame by rememberUpdatedState(if (useImage) camera.videoFrame else null)
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) ai.startLive { currentFrame } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(ai::loadModel) }
    DisposableEffect(glasses, cameraGranted) {
        if (cameraGranted) {
            if (glasses) stream.startStream() else stream.startPhoneCamera(activity)
        }
        onDispose { stream.stopStream(); ai.stop() }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("VisionClaw · Local CPU", style = MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !state.busy && !state.recording && !state.live) { Text("Load model") }
            OutlinedButton(onClick = onSettings) { Text("Settings") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { SettingsManager.captureSource = CaptureSource.PHONE }) { Text("Phone") }
            OutlinedButton(onClick = { SettingsManager.captureSource = CaptureSource.GLASSES }) { Text("Glasses") }
            if (!cameraGranted) Button(onClick = { cameraPermission.launch(Manifest.permission.CAMERA) }) { Text("Camera") }
        }
        camera.videoFrame?.let { Image(it.asImageBitmap(), "Current frame", Modifier.fillMaxWidth().height(220.dp)) }
        Text(when {
            state.userSpeaking -> "Listening to you"
            state.speaking && state.live -> "Speaking · listening for interruption"
            state.busy -> state.status
            state.live -> "Listening for your voice"
            else -> state.status
        }, style = MaterialTheme.typography.titleMedium)
        if (state.live) Text("Live microphone active · automatic turns", color = MaterialTheme.colorScheme.primary)
        Row { Checkbox(checked = useImage, onCheckedChange = { useImage = it }); Text("Include current camera frame") }
        OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Question") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = state.ready && !state.busy && !state.recording && prompt.isNotBlank(), onClick = { ai.ask(prompt, if (useImage) camera.videoFrame else null); prompt = "" }) { Text("Send") }
            Button(enabled = state.ready && (state.live || !state.busy), onClick = {
                if (state.live) ai.stop()
                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ai.startLive { currentFrame }
                else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text(if (state.live) "End Live" else "Start Live") }
            OutlinedButton(onClick = { ai.stop() }) { Text("Stop") }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(state.answer)
    }
}
