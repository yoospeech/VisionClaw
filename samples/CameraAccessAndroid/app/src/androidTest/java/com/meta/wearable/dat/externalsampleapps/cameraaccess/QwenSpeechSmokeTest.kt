package com.meta.wearable.dat.externalsampleapps.cameraaccess

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.GeminiConfig
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.LiteRtModelStore
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.QwenSpeech
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QwenSpeechSmokeTest {
    @Test
    fun synthesizesKoreanWithInstalledModel() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Install the Qwen3-TTS model first.", LiteRtModelStore.isTtsInstalled(context))
        val synth = QwenSpeech(context)
        val pcm = ByteArrayOutputStream()
        val start = SystemClock.elapsedRealtime()
        var firstChunkMs = 0L
        try {
            withTimeout(120_000) {
                synth.speak("안녕하세요. 오늘은 십이월 육일이고 기온은 영하 삼 도입니다.", "ko") { chunk ->
                    if (pcm.size() == 0) firstChunkMs = SystemClock.elapsedRealtime() - start
                    pcm.write(chunk)
                }
            }
        } finally {
            synth.close()
        }
        val samples = pcm.toByteArray()
        val rate = GeminiConfig.OUTPUT_AUDIO_SAMPLE_RATE
        assertTrue("Expected at least half a second of speech", samples.size >= rate)
        assertTrue("Expected audible samples", samples.any { it.toInt() != 0 })
        val wavHeader = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + samples.size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(samples.size).array()
        File(context.cacheDir, "qwen-korean-smoke.wav").outputStream().use {
            it.write(wavHeader)
            it.write(samples)
        }
        Log.i("QwenSpeechSmokeTest", "First audio chunk: ${firstChunkMs}ms, duration: ${samples.size / (rate * 2.0)}s")
    }
}
