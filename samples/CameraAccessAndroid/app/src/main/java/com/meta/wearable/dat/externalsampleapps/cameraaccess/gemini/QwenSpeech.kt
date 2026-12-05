package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import android.content.Context
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class QwenSpeech(private val context: Context) {
    private val access = Mutex()
    private var engine: TextToSpeech? = null

    suspend fun speak(text: String, language: String, play: (ByteArray) -> Unit) = withContext(Dispatchers.IO) {
        access.withLock {
            val tts = engine ?: TextToSpeech.create(
                TextToSpeechOptions(
                    baseOptions = BaseOptions.builder()
                        .setModelAssetPath(LiteRtModelStore.ttsModelFile(context).absolutePath)
                        .build(),
                    defaultVoiceId = "demo_speaker",
                    defaultLocale = "ko-KR",
                ),
            ).also { engine = it }
            var emitted = false
            tts.synthesizeStream(text, SynthesisOptions(voiceId = "demo_speaker", locale = language))
                .collect { chunk ->
                    currentCoroutineContext().ensureActive()
                    if (chunk.samples.isEmpty()) return@collect
                    check(chunk.sampleRateHz == GeminiConfig.OUTPUT_AUDIO_SAMPLE_RATE)
                    val pcm = ByteBuffer.allocate(chunk.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                    for (sample in chunk.samples) {
                        pcm.putShort((sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
                    }
                    currentCoroutineContext().ensureActive()
                    play(pcm.array())
                    emitted = true
                }
            check(emitted) { "Qwen3-TTS returned no audio" }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        access.withLock {
            val previous = engine
            engine = null
            previous?.close()
        }
    }

    companion object {
        val languages = setOf("ko", "en", "ja", "zh", "es", "fr", "de", "it", "pt", "ru")
    }
}
