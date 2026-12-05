package com.meta.wearable.dat.externalsampleapps.cameraaccess.localai

import android.app.Application
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.speech.tts.UtteranceProgressListener
import android.os.Bundle
import kotlin.math.sqrt
import java.util.concurrent.atomic.AtomicInteger
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.litertlm.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LocalState(val ready: Boolean = false, val busy: Boolean = false, val recording: Boolean = false, val status: String = "Select a Gemma 4 E2B .litertlm file", val answer: String = "", val live: Boolean = false, val speaking: Boolean = false, val userSpeaking: Boolean = false)

class LocalGemmaViewModel(app: Application) : AndroidViewModel(app) {
    private val mutable = MutableStateFlow(LocalState())
    val state = mutable.asStateFlow()
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var work: Job? = null
    private var recordingJob: Job? = null
    private var recorder: AudioRecord? = null
    private var audio = ByteArrayOutputStream()
    @Volatile private var ttsReady = false
    private var liveJob: Job? = null
    private var liveRecorder: AudioRecord? = null
    private var liveEpoch = 0
    private var turnEpoch = 0
    private var pendingSpeech = mutableSetOf<String>()
    private var speechCounter = 0
    private var resetConversation = false
    private var frameProvider: () -> Bitmap? = { null }
    private val tts = TextToSpeech(app) { ttsReady = it == TextToSpeech.SUCCESS }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {}
            override fun onDone(utteranceId: String) { finishedSpeech(utteranceId) }
            @Deprecated("Deprecated by Android") override fun onError(utteranceId: String) { finishedSpeech(utteranceId) }
            override fun onStop(utteranceId: String, interrupted: Boolean) { finishedSpeech(utteranceId) }
        })
    }

    private fun finishedSpeech(id: String) {
        viewModelScope.launch {
            pendingSpeech.remove(id)
            mutable.update { it.copy(speaking = pendingSpeech.isNotEmpty()) }
        }
    }

    private fun stopSpeech() {
        pendingSpeech.clear()
        tts.stop()
        mutable.update { it.copy(speaking = false) }
    }

    private fun enqueueSpeech(text: String) {
        if (!ttsReady || text.isBlank()) return
        val lang = if (text.any { it in '\uAC00'..'\uD7A3' }) Locale.KOREAN else Locale.ENGLISH
        val voice = tts.voices?.firstOrNull { it.locale.language == lang.language && !it.isNetworkConnectionRequired }
        if (voice == null) {
            mutable.update { it.copy(status = "No offline TTS voice installed") }
            return
        }
        tts.voice = voice
        val id = "local-${++speechCounter}"
        pendingSpeech.add(id)
        mutable.update { it.copy(speaking = true) }
        if (tts.speak(text, TextToSpeech.QUEUE_ADD, Bundle(), id) == TextToSpeech.ERROR) finishedSpeech(id)
    }

    fun loadModel(uri: Uri) {
        if (mutable.value.busy || mutable.value.recording || mutable.value.live || work?.isCompleted == false) return
        mutable.value = LocalState(busy = true, status = "Copying and loading model (CPU)…")
        work = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    conversation?.close(); conversation = null
                    engine?.close(); engine = null
                    val app = getApplication<Application>()
                    val file = File(app.filesDir, "local-model.litertlm")
                    app.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
                    val next = Engine(EngineConfig(modelPath = file.absolutePath, backend = Backend.CPU(), visionBackend = Backend.CPU(), audioBackend = Backend.CPU(), maxNumTokens = 4096))
                    try {
                        next.initialize()
                        conversation = next.createConversation()
                        engine = next
                    } catch (e: Exception) { runCatching { next.close() }; throw e }
                }
                mutable.value = LocalState(ready = true, status = "CPU model ready")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.value = LocalState(status = "Model error: ${e.message}") }
        }
    }

    fun ask(text: String, image: Bitmap?, wav: ByteArray? = null) {
        if (conversation == null || mutable.value.busy || mutable.value.recording || work?.isCompleted == false) return
        stopSpeech()
        val epoch = ++turnEpoch
        mutable.update { it.copy(busy = true, answer = "", status = "Generating locally…") }
        work = viewModelScope.launch {
            try {
                val conv = withContext(Dispatchers.IO) {
                    if (resetConversation) {
                        conversation?.close()
                        conversation = null
                        conversation = engine!!.createConversation()
                        resetConversation = false
                    }
                    checkNotNull(conversation)
                }
                val contents = withContext(Dispatchers.IO) {
                    val list = mutableListOf<Content>(Content.Text(text))
                    image?.let { bitmap ->
                        val ratio = minOf(1f, 768f / maxOf(bitmap.width, bitmap.height))
                        val scaled = Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * ratio).toInt()), maxOf(1, (bitmap.height * ratio).toInt()), true)
                        val bytes = ByteArrayOutputStream().use { out -> scaled.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
                        list.add(Content.ImageBytes(bytes))
                    }
                    wav?.let { list.add(Content.AudioBytes(it)) }
                    Contents.of(list)
                }
                val buffer = StringBuilder()
                conv.sendMessageStream(contents).collect { message ->
                    if (epoch != turnEpoch) return@collect
                    val delta = message.toString()
                    mutable.update { it.copy(answer = it.answer + delta) }
                    buffer.append(delta)
                    // Queue complete clauses; never wait for the entire response.
                    while (true) {
                        val boundary = buffer.indexOfFirst { it in ".!?。！？\n" }
                        val end = if (boundary >= 0) boundary + 1
                            else if (buffer.length >= 100) buffer.lastIndexOf(" ", 80).takeIf { it > 20 }?.plus(1) ?: -1
                            else -1
                        if (end <= 0) break
                        enqueueSpeech(buffer.substring(0, end).trim())
                        buffer.delete(0, end)
                    }
                }
                if (epoch == turnEpoch) enqueueSpeech(buffer.toString().trim())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.update { it.copy(status = "Inference error: ${e.message}") } }
            finally { if (epoch == turnEpoch) mutable.update { it.copy(busy = false, status = if (it.status == "Generating locally…") "CPU model ready" else it.status) } }
        }
    }

    // Continuous 20 ms PCM frames. Energy VAD is a baseline, not a learned VAD.
    @android.annotation.SuppressLint("MissingPermission")
    fun startLive(provider: () -> Bitmap?) {
        if (!mutable.value.ready || mutable.value.busy || mutable.value.recording || mutable.value.live || liveJob?.isCompleted == false) return
        frameProvider = provider
        val epoch = ++liveEpoch
        val size = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (size <= 0) { mutable.update { it.copy(status = "Audio buffer unavailable") }; return }
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(size, 4096))
        } catch (e: Exception) { mutable.update { it.copy(status = "Mic error: ${e.message}") }; return }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); mutable.update { it.copy(status = "Mic unavailable") }; return }
        val aec = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
        val ns = runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
        try { rec.startRecording() } catch (e: Exception) {
            aec?.release(); ns?.release(); rec.release()
            mutable.update { it.copy(status = "Mic start failed: ${e.message}") }; return
        }
        liveRecorder = rec
        mutable.update { it.copy(live = true, status = if (aec?.enabled == true) "Listening · AEC enabled" else "Listening · AEC unavailable") }
        liveJob = viewModelScope.launch(Dispatchers.IO) {
            val frame = ShortArray(320)
            val pre = java.util.ArrayDeque<ByteArray>()
            var utterance: ByteArrayOutputStream? = null
            var voiced = 0
            var silence = 0
            var noise = 100.0
            try {
                while (isActive) {
                    val n = rec.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                    if (n <= 0) break
                    val rms = sqrt((0 until n).sumOf { frame[it].toDouble() * frame[it] } / n)
                    val playing = state.value.speaking
                    val threshold = maxOf(if (playing) 950.0 else 350.0, noise * if (playing) 5.0 else 3.0)
                    val speech = rms > threshold
                    if (!speech && utterance == null && !playing) noise = noise * 0.98 + rms * 0.02
                    val bytes = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN).apply { for (i in 0 until n) putShort(frame[i]) }.array()
                    if (utterance == null) {
                        pre.addLast(bytes)
                        while (pre.size > 12) pre.removeFirst()
                        voiced = if (speech) voiced + 1 else 0
                        if (voiced >= if (playing) 8 else 5) {
                            utterance = ByteArrayOutputStream()
                            pre.forEach { utterance!!.write(it) }
                            pre.clear()
                            silence = 0
                            withContext(Dispatchers.Main.immediate) {
                                if (epoch == liveEpoch) {
                                    mutable.update { it.copy(userSpeaking = true) }
                                    interruptTurn()
                                }
                            }
                        }
                    } else {
                        utterance.write(bytes)
                        silence = if (speech) 0 else silence + 1
                        if (silence >= 30 || utterance.size() >= 480000) {
                            val pcm = utterance.toByteArray()
                            utterance = null
                            voiced = 0
                            silence = 0
                            withContext(Dispatchers.Main.immediate) {
                                if (epoch == liveEpoch) {
                                    mutable.update { it.copy(userSpeaking = false) }
                                    // Serialize new turns after native cancellation finishes.
                                    work?.join()
                                    if (epoch == liveEpoch) ask("Listen to the user and answer briefly in their language.", frameProvider(), wave(pcm))
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { withContext(Dispatchers.Main.immediate) { if (epoch == liveEpoch) mutable.update { it.copy(status = "Live mic error: ${e.message}") } } }
            finally {
                runCatching { rec.stop() }
                aec?.release(); ns?.release(); rec.release()
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    if (liveRecorder === rec) liveRecorder = null
                    if (epoch == liveEpoch) mutable.update { it.copy(live = false, userSpeaking = false) }
                }
            }
        }
    }

    private fun interruptTurn() {
        stopSpeech()
        if (mutable.value.busy && mutable.value.ready) {
            ++turnEpoch
            resetConversation = true
            runCatching { conversation?.cancelProcess() }
            work?.cancel()
            mutable.update { it.copy(busy = false, status = "Interrupted") }
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun startRecording() {
        if (!mutable.value.ready || mutable.value.busy || mutable.value.recording || mutable.value.live) return
        stopSpeech()
        try {
            val size = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            require(size > 0)
            val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(size, 4096))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); error("Microphone unavailable") }
            recorder = rec
            audio = ByteArrayOutputStream()
            rec.startRecording()
            mutable.update { it.copy(recording = true, status = "Recording (max 15 seconds)") }
            recordingJob = viewModelScope.launch(Dispatchers.IO) {
                val buffer = ByteArray(2048)
                while (isActive && audio.size() < 480000) {
                    val n = rec.read(buffer, 0, buffer.size)
                    if (n <= 0) break
                    audio.write(buffer, 0, minOf(n, 480000 - audio.size()))
                }
            }
        } catch (e: Exception) {
            recorder?.release(); recorder = null
            mutable.update { it.copy(recording = false, status = "Microphone error: ${e.message}") }
        }
    }

    fun finishRecording(image: Bitmap?) {
        if (!mutable.value.recording) return
        val job = recordingJob
        val rec = recorder
        recorder = null
        runCatching { rec?.stop() }
        viewModelScope.launch {
            job?.cancelAndJoin()
            rec?.release()
            val pcm = audio.toByteArray()
            mutable.update { it.copy(recording = false, status = "CPU model ready") }
            if (pcm.isNotEmpty()) ask("Listen to the user and answer briefly in their language.", image, wave(pcm))
        }
    }

    private fun wave(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVEfmt ".toByteArray()); putInt(16)
        putShort(1); putShort(1); putInt(16000); putInt(32000); putShort(2); putShort(16)
        put("data".toByteArray()); putInt(pcm.size); put(pcm)
    }.array()

    fun stop() {
        ++liveEpoch
        liveJob?.cancel()
        runCatching { liveRecorder?.stop() }
        interruptTurn()
        mutable.update { it.copy(live = false, userSpeaking = false) }
        val rec = recorder
        recorder = null
        runCatching { rec?.stop() }
        val job = recordingJob
        recordingJob = null
        viewModelScope.launch { job?.cancelAndJoin(); rec?.release() }
        mutable.update { it.copy(recording = false) }
    }

    override fun onCleared() {
        stop()
        tts.shutdown()
        runCatching { conversation?.close() }
        runCatching { engine?.close() }
        super.onCleared()
    }
}
