package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ContactDialer.VoiceUtterance
import kotlinx.coroutines.flow.update
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.OpenClawBridge
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.OpenClawEventClient
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.OpenClawConnectionState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolCallRouter
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolCallStatus
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolResult
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolDeclarations
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.SessionTool
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.StreamingMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class GeminiUiState(
    val isGeminiActive: Boolean = false,
    val isGlassesAudioReady: Boolean = false,
    val connectionState: GeminiConnectionState = GeminiConnectionState.Disconnected,
    val isModelSpeaking: Boolean = false,
    val errorMessage: String? = null,
    val userTranscript: String = "",
    val aiTranscript: String = "",
    val toolCallStatus: ToolCallStatus = ToolCallStatus.Idle,
    val openClawConnectionState: OpenClawConnectionState = OpenClawConnectionState.NotConfigured,
)

class GeminiSessionViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        private const val TAG = "GeminiSessionVM"
    }

    private val _uiState = MutableStateFlow(GeminiUiState())
    val uiState: StateFlow<GeminiUiState> = _uiState.asStateFlow()

    private val speech = MutableStateFlow(VoiceUtterance())

    fun latestVoiceUtterance(): VoiceUtterance = speech.value

    private val geminiService = GeminiLiveService()
    private val openClawBridge = OpenClawBridge()
    private var toolCallRouter: ToolCallRouter? = null
    private val audioManager = AudioManager(application)
    private val eventClient = OpenClawEventClient()
    private var lastVideoFrameTime: Long = 0
    private var stateObservationJob: Job? = null
    private var sessionJob: Job? = null
    private var captureJob: Job? = null

    var streamingMode: StreamingMode = StreamingMode.GLASSES

    fun startSession(
        findNearbyPlaces: suspend (String, Boolean) -> ToolResult,
        contactDial: suspend (Map<String, Any?>) -> ToolResult,
        requireGlassesAudio: Boolean = false,
    ) {
        if (_uiState.value.isGeminiActive) return

        if (!GeminiConfig.isConfigured) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Gemini API key not configured. Open Settings and add your key from https://aistudio.google.com/apikey"
            )
            return
        }

        _uiState.value = _uiState.value.copy(isGeminiActive = true)

        // Wire audio callbacks
        audioManager.canStartSpeech = {
            geminiService.connectionState.value == GeminiConnectionState.Ready &&
                (!requireGlassesAudio || _uiState.value.isGlassesAudioReady)
        }
        audioManager.onAudioCaptured = geminiService::sendAudio
        audioManager.onSpeechStarted = {
            speech.update { VoiceUtterance(id = it.id + 1) }
            geminiService.sendActivityStart()
        }
        audioManager.onSpeechEnded = geminiService::sendActivityEnd

        geminiService.onAudioReceived = { data ->
            if (!requireGlassesAudio || _uiState.value.isGlassesAudioReady) audioManager.playAudio(data)
        }

        geminiService.onInterrupted = {
            audioManager.stopPlayback()
        }

        geminiService.onTurnComplete = {
            _uiState.value = _uiState.value.copy(userTranscript = "")
        }

        geminiService.onInputTranscription = { text ->
            speech.update { it.copy(text = (it.text + text).take(300)) }
            _uiState.value = _uiState.value.copy(
                userTranscript = _uiState.value.userTranscript + text,
                aiTranscript = ""
            )
        }

        geminiService.onOutputTranscription = { text ->
            _uiState.value = _uiState.value.copy(
                aiTranscript = _uiState.value.aiTranscript + text
            )
        }

        geminiService.onDisconnected = { reason ->
            if (_uiState.value.isGeminiActive) {
                stopSession()
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Connection lost: ${reason ?: "Unknown error"}"
                )
            }
        }

        captureJob = viewModelScope.launch capture@{
            if (!_uiState.value.isGeminiActive) return@capture
            try {
                if (requireGlassesAudio) audioManager.requestGlassesRoute()
                audioManager.startCapture()
            } catch (e: Exception) {
                stopSession()
                _uiState.value = _uiState.value.copy(errorMessage = "Audio setup failed: ${e.message}")
                return@capture
            }
            if (requireGlassesAudio) {
                val ready = withTimeoutOrNull(6_000) {
                    while (!audioManager.hasGlassesRoute()) delay(100)
                    true
                } == true
                if (!ready) {
                    stopSession()
                    _uiState.value = _uiState.value.copy(
                        errorMessage = "Glasses call audio was not ready. Check the Bluetooth call connection.",
                    )
                    return@capture
                }
                _uiState.value = _uiState.value.copy(isGlassesAudioReady = true)
                while (isActive) {
                    delay(250)
                    if (!audioManager.hasGlassesRoute()) {
                        stopSession()
                        _uiState.value = _uiState.value.copy(errorMessage = "Glasses call audio disconnected.")
                        return@capture
                    }
                }
            }
        }

        if (!_uiState.value.isGeminiActive) return

        // Check OpenClaw and start session
        sessionJob = viewModelScope.launch {
            openClawBridge.checkConnection()
            openClawBridge.resetSession()

            // Wire tool call handling
            val interpretation = InterpretationFeature()
            val tools = buildList {
                add(SessionTool(ToolDeclarations.nearbyPlaces()) { args ->
                    findNearbyPlaces(args["query"] as? String ?: "", args["openNow"] == true)
                })
                add(SessionTool(ToolDeclarations.contactDial(), handle = contactDial))
                add(interpretation.tool)
                if (GeminiConfig.isOpenClawConfigured) {
                    add(SessionTool(ToolDeclarations.execute()) { args ->
                        openClawBridge.delegateTask(
                            task = args["task"]?.toString() ?: args.toString(),
                            toolName = "execute",
                        )
                    })
                }
            }
            toolCallRouter = ToolCallRouter(openClawBridge, viewModelScope, tools, interpretation::allows)

            geminiService.onToolCall = { toolCall ->
                for (call in toolCall.functionCalls) {
                    toolCallRouter?.handleToolCall(call) { response ->
                        geminiService.sendToolResponse(response)
                    }
                }
            }

            geminiService.onToolCallCancellation = { cancellation ->
                toolCallRouter?.cancelToolCalls(cancellation.ids)
            }

            // Observe service state
            stateObservationJob = viewModelScope.launch {
                while (isActive) {
                    delay(100)
                    _uiState.value = _uiState.value.copy(
                        connectionState = geminiService.connectionState.value,
                        isModelSpeaking = geminiService.isModelSpeaking.value,
                        toolCallStatus = openClawBridge.lastToolCallStatus.value,
                        openClawConnectionState = openClawBridge.connectionState.value,
                    )
                }
            }

            // Connect to Gemini
            geminiService.connect(tools) { setupOk ->
                if (!setupOk) {
                    val msg = when (val state = geminiService.connectionState.value) {
                        is GeminiConnectionState.Error -> state.message
                        else -> "Failed to connect to Gemini"
                    }
                    viewModelScope.launch {
                        if (!_uiState.value.isGeminiActive) return@launch
                        stopSession()
                        _uiState.value = _uiState.value.copy(errorMessage = msg)
                    }
                    return@connect
                }

                // Connect to OpenClaw event stream for proactive notifications
                if (SettingsManager.proactiveNotificationsEnabled) {
                    eventClient.onNotification = { text ->
                        val state = _uiState.value
                        if (state.isGeminiActive && state.connectionState == GeminiConnectionState.Ready) {
                            geminiService.sendTextMessage(text)
                        }
                    }
                    eventClient.connect()
                }
            }
        }
    }

    fun stopSession() {
        sessionJob?.cancel()
        sessionJob = null
        captureJob?.cancel()
        captureJob = null
        eventClient.disconnect()
        toolCallRouter?.cancelAll()
        toolCallRouter = null
        audioManager.stopCapture()
        geminiService.disconnect()
        stateObservationJob?.cancel()
        stateObservationJob = null
        _uiState.value = GeminiUiState()
    }

    fun setCameraEnabled(enabled: Boolean) {
        geminiService.setCameraEnabled(enabled)
    }

    fun sendVideoFrameIfThrottled(bitmap: Bitmap) {
        if (!geminiService.isCameraEnabled || !SettingsManager.videoStreamingEnabled) return
        if (!_uiState.value.isGeminiActive) return
        if (_uiState.value.connectionState != GeminiConnectionState.Ready) return
        val now = System.currentTimeMillis()
        if (now - lastVideoFrameTime < GeminiConfig.VIDEO_FRAME_INTERVAL_MS) return
        lastVideoFrameTime = now
        geminiService.sendVideoFrame(bitmap)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    override fun onCleared() {
        super.onCleared()
        stopSession()
    }
}
