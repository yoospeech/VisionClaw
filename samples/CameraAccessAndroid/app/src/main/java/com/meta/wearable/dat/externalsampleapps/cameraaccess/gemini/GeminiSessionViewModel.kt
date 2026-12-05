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
import com.meta.wearable.dat.externalsampleapps.cameraaccess.places.NearbyPlaces
import org.json.JSONObject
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
    val googleSearchAnswer: ToolResult.GoogleSearchAnswer? = null,
    val googleSearchStatus: ToolCallStatus = ToolCallStatus.Idle,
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

    private val geminiService = LiteRtLiveService(application)
    private val googleSearch = GoogleSearchClient()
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
        nearbyPlaces: NearbyPlaces,
        contactDial: suspend (Map<String, Any?>) -> ToolResult,
        requireGlassesAudio: Boolean = false,
    ) {
        if (_uiState.value.isGeminiActive) return

        _uiState.value = _uiState.value.copy(isGeminiActive = true)

        // Wire audio callbacks
        audioManager.canStartSpeech = {
            geminiService.connectionState.value == GeminiConnectionState.Ready &&
                (!requireGlassesAudio || _uiState.value.isGlassesAudioReady)
        }
        audioManager.onAudioCaptured = geminiService::sendAudio
        audioManager.isAssistantSpeaking = { geminiService.isModelSpeaking.value }
        audioManager.onSpeechStarted = {
            speech.update { VoiceUtterance(id = it.id + 1) }
            geminiService.sendActivityStart()
        }
        audioManager.onSpeechEnded = geminiService::sendActivityEnd

        geminiService.onInterrupted = {
            audioManager.stopPlayback()
        }
        geminiService.onPcmAudio = audioManager::playAudio
        geminiService.onNeuralVoiceUnavailable = {
            _uiState.update { it.copy(errorMessage = "Qwen3-TTS could not start. Using the Android voice.") }
        }
        geminiService.onAudioUnavailable = {
            _uiState.update { it.copy(errorMessage = "Install an offline Android voice for spoken answers.") }
        }

        geminiService.onTurnComplete = {
            _uiState.value = _uiState.value.copy(userTranscript = "")
        }

        geminiService.onInputTranscription = { text ->
            speech.update { it.copy(text = (it.text + text).take(300)) }
            _uiState.value = _uiState.value.copy(
                userTranscript = _uiState.value.userTranscript + text,
                aiTranscript = "",
                googleSearchAnswer = null,
                googleSearchStatus = ToolCallStatus.Idle,
            )
        }

        geminiService.onOutputTranscription = { text ->
            _uiState.value = _uiState.value.copy(
                aiTranscript = _uiState.value.aiTranscript + text
            )
        }
        geminiService.onGoogleSearchAnswer = { answer ->
            _uiState.update { it.copy(aiTranscript = answer.text, googleSearchAnswer = answer) }
        }

        geminiService.onDisconnected = { reason ->
            if (_uiState.value.isGeminiActive) {
                stopSession()
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Connection lost: ${reason ?: "Unknown error"}"
                )
            }
        }

        // Check OpenClaw and start session
        sessionJob = viewModelScope.launch {
            openClawBridge.checkConnection()
            openClawBridge.resetSession()

            // Wire tool call handling
            val interpretation = InterpretationFeature()
            val tools = buildList {
                add(SessionTool(ToolDeclarations.currentWeather()) { args ->
                    nearbyPlaces.weather(args["city"] as? String ?: "")
                })
                add(SessionTool(ToolDeclarations.currentArea()) { nearbyPlaces.searchArea() })
                add(SessionTool(ToolDeclarations.nearbyPlaces(NearbyPlaces.categories.keys)) { args ->
                    val query = args["query"] as? String ?: ""
                    val openNow = args["openNow"] == true
                    if (query.isNotBlank() && SettingsManager.googleSearchApiKey.isNotBlank()) {
                        val area = nearbyPlaces.searchArea()
                        if (area !is ToolResult.Success) return@SessionTool area
                        val availability = if (openNow) "Verify current opening status from sources." else ""
                        return@SessionTool searchWeb("$query near ${area.result}. $availability")
                    }
                    val result = nearbyPlaces.search(query, openNow, args["category"] as? String ?: "")
                    if (result !is ToolResult.Success || !GeminiConfig.isOpenClawConfigured) return@SessionTool result
                    val matches = JSONObject(result.result)
                    val area = matches.optString("search_area").takeUnless { matches.isNull("search_area") }
                    if (area.isNullOrBlank() || (!openNow && matches.optJSONArray("places")?.length() != 0)) {
                        return@SessionTool result
                    }
                    val availability = if (openNow) "Verify current opening status from sources." else ""
                    val webResult = searchWeb("$query near $area. $availability")
                    if (webResult is ToolResult.Success) webResult else result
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
                add(SessionTool(ToolDeclarations.search()) { args ->
                    val query = (args["query"] as? String)?.trim().orEmpty()
                    if (query.isEmpty() || query.length > 500) {
                        ToolResult.Failure("A search query of 1–500 characters is required.")
                    } else if (SettingsManager.googleSearchApiKey.isBlank() && !GeminiConfig.isOpenClawConfigured) {
                        ToolResult.Failure("Add a Gemini API key in Settings > Google Search to use web search.")
                    } else if (args["nearMe"] == true) {
                        val area = nearbyPlaces.searchArea()
                        if (area is ToolResult.Success) searchWeb("$query near ${area.result}") else area
                    } else searchWeb(query)
                })
            }
            toolCallRouter = ToolCallRouter(openClawBridge, viewModelScope, tools, interpretation::allows)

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

            geminiService.connect(tools, interpretation::currentInstruction, interpretation::preferredVoiceLanguage, { name, args ->
                toolCallRouter?.execute(name, args) ?: ToolResult.Failure("Session ended.")
            }) { setupOk ->
                if (!setupOk) {
                    val msg = when (val state = geminiService.connectionState.value) {
                        is GeminiConnectionState.Error -> state.message
                        else -> "Failed to load the LiteRT-LM model"
                    }
                    viewModelScope.launch {
                        if (!_uiState.value.isGeminiActive) return@launch
                        stopSession()
                        _uiState.value = _uiState.value.copy(errorMessage = msg)
                    }
                    return@connect
                }

                startAudio(requireGlassesAudio)
                if (!_uiState.value.isGeminiActive) return@connect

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

    private suspend fun searchWeb(query: String): ToolResult {
        val key = SettingsManager.googleSearchApiKey
        if (key.isNotBlank()) {
            val name = "Google Search"
            _uiState.update { it.copy(googleSearchStatus = ToolCallStatus.Executing(name)) }
            return try {
                googleSearch.search(key, query).also { result ->
                    val status = if (result is ToolResult.Failure) ToolCallStatus.Failed(name, result.error)
                        else ToolCallStatus.Completed(name)
                    _uiState.update { it.copy(googleSearchStatus = status) }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(googleSearchStatus = ToolCallStatus.Cancelled(name)) }
                throw cancelled
            }
        }
        return openClawBridge.delegateTask(
            task = "Search the web for current information about: $query. Return a concise answer with sources.",
            toolName = "search_web",
        )
    }

    private fun startAudio(requireGlassesAudio: Boolean) {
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
        geminiService.close()
    }
}
