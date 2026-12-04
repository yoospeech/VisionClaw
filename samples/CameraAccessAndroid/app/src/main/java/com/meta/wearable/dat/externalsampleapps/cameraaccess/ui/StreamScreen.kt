/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ContactDialer
import android.media.AudioManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.MainActivity
import com.meta.wearable.dat.externalsampleapps.cameraaccess.R
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.GeminiSessionViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.places.NearbyPlaces
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.StreamViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.StreamingMode
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.webrtc.WebRTCSessionViewModel
import kotlinx.coroutines.delay

@Composable
fun StreamScreen(
    wearablesViewModel: WearablesViewModel,
    isPhoneMode: Boolean = false,
    isGlassesAudioOnly: Boolean = false,
    modifier: Modifier = Modifier,
    streamViewModel: StreamViewModel =
        viewModel(
            factory =
                StreamViewModel.Factory(
                    application = (LocalActivity.current as ComponentActivity).application,
                    wearablesViewModel = wearablesViewModel,
                ),
        ),
    geminiViewModel: GeminiSessionViewModel = viewModel(),
    webrtcViewModel: WebRTCSessionViewModel = viewModel(),
) {
    val streamUiState by streamViewModel.uiState.collectAsStateWithLifecycle()
    val geminiUiState by geminiViewModel.uiState.collectAsStateWithLifecycle()
    val webrtcUiState by webrtcViewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val activity = LocalActivity.current as MainActivity
    val nearbyPlaces = remember(activity) {
        NearbyPlaces(activity.applicationContext, activity::requestLocationPermission)
    }
    var cameraEnabled by rememberSaveable(isGlassesAudioOnly) { mutableStateOf(!isGlassesAudioOnly) }
    var callHandoff by rememberSaveable { mutableStateOf(false) }
    var leftForCall by rememberSaveable { mutableStateOf(false) }
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val cameraActive = !callHandoff && !isGlassesAudioOnly && cameraEnabled

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    resumed = false
                    if (callHandoff) leftForCall = true
                }
                Lifecycle.Event.ON_RESUME -> resumed = true
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun startGemini() {
        geminiViewModel.setCameraEnabled(cameraEnabled)
        geminiViewModel.startSession(
            nearbyPlaces::search,
            ContactDialer(activity, geminiViewModel::latestVoiceUtterance) { intent ->
                callHandoff = true
                leftForCall = false
                try {
                    webrtcViewModel.stopSession()
                    streamViewModel.stopStream()
                    geminiViewModel.stopSession()
                    activity.startActivity(intent)
                } catch (error: RuntimeException) {
                    leftForCall = true
                    Toast.makeText(activity, "Could not place the call.", Toast.LENGTH_LONG).show()
                    throw error
                }
            }::handle,
            requireGlassesAudio = !isPhoneMode,
        )
    }

    LaunchedEffect(isPhoneMode, isGlassesAudioOnly) {
        if (!isPhoneMode && !callHandoff) startGemini()
    }

    LaunchedEffect(callHandoff, leftForCall, resumed) {
        if (!callHandoff || !leftForCall || !resumed) return@LaunchedEffect
        val systemAudio = activity.getSystemService(AudioManager::class.java)
        // If the user opens the app while the call is still active, keep the call audio route.
        while (systemAudio?.mode == AudioManager.MODE_IN_CALL ||
            systemAudio?.mode == AudioManager.MODE_RINGTONE
        ) {
            delay(500)
        }
        callHandoff = false
        leftForCall = false
        startGemini()
    }

    // Wire Gemini VM to Stream VM for frame forwarding
    LaunchedEffect(geminiViewModel) {
        streamViewModel.geminiViewModel = geminiViewModel
    }

    // Wire WebRTC VM to Stream VM for frame forwarding
    LaunchedEffect(webrtcViewModel) {
        streamViewModel.webrtcViewModel = webrtcViewModel
    }

    DisposableEffect(isPhoneMode, cameraActive, lifecycleOwner) {
        geminiViewModel.streamingMode = if (isPhoneMode) StreamingMode.PHONE else StreamingMode.GLASSES
        geminiViewModel.setCameraEnabled(cameraEnabled)
        if (cameraActive) {
            if (isPhoneMode) streamViewModel.startPhoneCamera(lifecycleOwner)
            else streamViewModel.startStream()
        }
        onDispose { streamViewModel.stopStream() }
    }

    // Clean up on exit
    DisposableEffect(Unit) {
        onDispose {
            if (geminiViewModel.uiState.value.isGeminiActive) {
                geminiViewModel.stopSession()
            }
            if (webrtcViewModel.uiState.value.isActive) {
                webrtcViewModel.stopSession()
            }
        }
    }

    // Show errors as toasts
    LaunchedEffect(geminiUiState.errorMessage) {
        geminiUiState.errorMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            geminiViewModel.clearError()
        }
    }
    LaunchedEffect(webrtcUiState.errorMessage) {
        webrtcUiState.errorMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            webrtcViewModel.clearError()
        }
    }

    Box(modifier = modifier.fillMaxSize().background(AppColor.DarkBackdrop)) {
        // Video feed
        streamUiState.videoFrame?.takeIf { cameraActive }?.let { videoFrame ->
            Image(
                bitmap = videoFrame.asImageBitmap(),
                contentDescription = stringResource(R.string.live_stream),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }

        if (cameraActive && streamUiState.streamSessionState == StreamState.STARTING) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Overlays + controls
        Box(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            // Top overlays (below status bar)
            Column(modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 8.dp)) {
                // Gemini overlay
                if (geminiUiState.isGeminiActive) {
                    GeminiOverlay(uiState = geminiUiState)
                }

                // WebRTC overlay
                if (webrtcUiState.isActive) {
                    Spacer(modifier = Modifier.height(4.dp))
                    WebRTCOverlay(uiState = webrtcUiState)
                }
            }

            // Controls at bottom
            ControlsRow(
                onStopStream = {
                    if (geminiUiState.isGeminiActive) geminiViewModel.stopSession()
                    if (webrtcUiState.isActive) webrtcViewModel.stopSession()
                    streamViewModel.stopStream()
                    wearablesViewModel.navigateToDeviceSelection()
                },
                onCapturePhoto = { streamViewModel.capturePhoto() },
                isCameraEnabled = cameraActive,
                showVideoControls = !isGlassesAudioOnly,
                onToggleCamera = {
                    val enabled = !cameraEnabled
                    geminiViewModel.setCameraEnabled(enabled)
                    cameraEnabled = enabled
                },
                onToggleAI = toggleAI@{
                    if (callHandoff) return@toggleAI
                    if (geminiUiState.isGeminiActive) {
                        geminiViewModel.stopSession()
                    } else {
                        startGemini()
                    }
                },
                isAIActive = geminiUiState.isGeminiActive,
                onToggleLive = toggleLive@{
                    if (callHandoff) return@toggleLive
                    if (webrtcUiState.isActive) {
                        webrtcViewModel.stopSession()
                    } else {
                        webrtcViewModel.startSession()
                    }
                },
                isLiveActive = webrtcUiState.isActive,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    // Share photo dialog
    streamUiState.capturedPhoto?.let { photo ->
        if (streamUiState.isShareDialogVisible) {
            SharePhotoDialog(
                photo = photo,
                onDismiss = { streamViewModel.hideShareDialog() },
                onShare = { bitmap ->
                    streamViewModel.sharePhoto(bitmap)
                    streamViewModel.hideShareDialog()
                },
            )
        }
    }
}
