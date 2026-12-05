package com.meta.wearable.dat.externalsampleapps.cameraaccess.localai

import android.app.Application
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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

data class LocalState(val ready: Boolean = false, val busy: Boolean = false, val recording: Boolean = false, val status: String = "Select a Gemma 4 E2B .litertlm file", val answer: String = "")

class LocalGemmaViewModel(app: Application) : AndroidViewModel(app) {
    private val mutable = MutableStateFlow(LocalState())
    val state = mutable.asStateFlow()
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var work: Job? = null
    private var recordingJob: Job? = null
    private var recorder: AudioRecord? = null
    private var audio = ByteArrayOutputStream()
    private var ttsReady = false
    private val tts = TextToSpeech(app) { ttsReady = it == TextToSpeech.SUCCESS }

    fun loadModel(uri: Uri) {
        if (mutable.value.busy || mutable.value.recording) return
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
        val conv = conversation ?: return
        if (mutable.value.busy || mutable.value.recording) return
        tts.stop()
        mutable.update { it.copy(busy = true, answer = "", status = "Generating locally…") }
        work = viewModelScope.launch {
            try {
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
                conv.sendMessageStream(contents).collect { message ->
                    mutable.update { it.copy(answer = it.answer + message.toString()) }
                }
                val answer = mutable.value.answer
                if (ttsReady && answer.isNotBlank()) {
                    val lang = if (answer.any { it in '\uAC00'..'\uD7A3' }) Locale.KOREAN else Locale.ENGLISH
                    val voice = tts.voices?.firstOrNull { it.locale.language == lang.language && !it.isNetworkConnectionRequired }
                    if (voice != null) { tts.voice = voice; tts.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "local-answer") }
                    else mutable.update { it.copy(status = "No offline TTS voice installed") }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.update { it.copy(status = "Inference error: ${e.message}") } }
            finally { mutable.update { it.copy(busy = false, status = if (it.status == "Generating locally…") "CPU model ready" else it.status) } }
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun startRecording() {
        if (!mutable.value.ready || mutable.value.busy || mutable.value.recording) return
        tts.stop()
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
        tts.stop()
        if (mutable.value.ready && mutable.value.busy) {
            runCatching { conversation?.cancelProcess() }
            work?.cancel()
        }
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
