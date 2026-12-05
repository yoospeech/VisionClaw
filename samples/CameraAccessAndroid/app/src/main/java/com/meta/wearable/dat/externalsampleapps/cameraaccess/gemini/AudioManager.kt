package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager as AndroidAudioManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import android.media.audiofx.AcousticEchoCanceler

class AudioManager(context: Context) {
    companion object {
        private const val TAG = "AudioManager"
        private const val FRAME_MS = 20
        private const val START_FRAMES = 3
        private const val END_FRAMES = 25
        private const val PREROLL_FRAMES = 6
        private const val SPEECH_RMS = 650
    }

    private val systemAudio = checkNotNull(context.getSystemService(AndroidAudioManager::class.java))
    private var previousAudioMode: Int? = null
    private var glassesOutputId: Int? = null

    fun requestGlassesRoute() {
        val device = systemAudio.availableCommunicationDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO &&
                it.productName.toString().let { name ->
                    name.contains("Ray-Ban", ignoreCase = true) ||
                        name.contains("Ray Ban", ignoreCase = true) ||
                        name.contains("RayBan", ignoreCase = true) ||
                        name.contains("Meta", ignoreCase = true)
                }
        } ?: error("Connect your Ray-Ban Meta glasses and enable Phone calls in Bluetooth settings.")
        previousAudioMode = systemAudio.mode
        systemAudio.mode = AndroidAudioManager.MODE_IN_COMMUNICATION
        check(systemAudio.setCommunicationDevice(device)) { "Android could not select the glasses for calls." }
        glassesOutputId = device.id
    }

    fun hasGlassesRoute(): Boolean =
        audioRecord?.routedDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO &&
            audioTrack?.routedDevice?.let { output ->
                output.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO && output.id == glassesOutputId
            } == true

    var canStartSpeech: () -> Boolean = { true }
    var isAssistantSpeaking: () -> Boolean = { false }
    var onAudioCaptured: ((ByteArray) -> Unit)? = null

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var captureThread: Thread? = null
    @Volatile
    private var isCapturing = false
    var onSpeechStarted: (() -> Unit)? = null
    var onSpeechEnded: (() -> Unit)? = null

    private var echoCanceler: AcousticEchoCanceler? = null
    private val playbackLock = Any()
    private var playbackGeneration = 0
    private var userSpeaking = false

    @SuppressLint("MissingPermission")
    fun startCapture() {
        if (isCapturing) return

        val bufferSize = AudioRecord.getMinBufferSize(
            GeminiConfig.INPUT_AUDIO_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            GeminiConfig.INPUT_AUDIO_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(GeminiConfig.OUTPUT_AUDIO_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(
                AudioTrack.getMinBufferSize(
                    GeminiConfig.OUTPUT_AUDIO_SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ) * 2
            )
            .build()

        val recorder = checkNotNull(audioRecord)
        echoCanceler = try {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(recorder.audioSessionId)?.also {
                    if (!it.enabled && it.hasControl()) it.enabled = true
                }
            } else null
        } catch (error: RuntimeException) {
            Log.w(TAG, "Unable to enable echo cancellation", error)
            null
        }
        Log.d(TAG, "Echo cancellation enabled: ${echoCanceler?.enabled == true}")
        recorder.startRecording()
        audioTrack?.play()
        isCapturing = true

        captureThread = Thread({ captureSpeech(recorder) }, "audio-capture").also { it.start() }
        Log.d(TAG, "Audio capture started (16kHz mono PCM16)")
    }

    private fun captureSpeech(recorder: AudioRecord) {
        val frame = ByteArray(GeminiConfig.INPUT_AUDIO_SAMPLE_RATE * FRAME_MS / 1000 * 2)
        val preroll = ArrayDeque<ByteArray>(PREROLL_FRAMES)
        var speechFrames = 0
        var silenceFrames = 0
        var active = false
        while (isCapturing) {
            val read = recorder.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
            if (read <= 0 || !isCapturing) break
            if (!active && !canStartSpeech()) {
                preroll.clear()
                speechFrames = 0
                continue
            }
            val assistantSpeaking = !active && isAssistantSpeaking()
            val voiced = hasSpeechEnergy(frame, read, if (assistantSpeaking) 950 else SPEECH_RMS)
            val chunk = frame.copyOf(read)
            if (!active) {
                if (preroll.size == PREROLL_FRAMES) preroll.removeFirst()
                preroll.addLast(chunk)
                speechFrames = if (voiced) speechFrames + 1 else 0
                if (speechFrames < if (assistantSpeaking) 7 else START_FRAMES) continue
                active = true
                silenceFrames = 0
                synchronized(playbackLock) {
                    userSpeaking = true
                    stopPlayback()
                }
                onSpeechStarted?.invoke()
                while (preroll.isNotEmpty()) onAudioCaptured?.invoke(preroll.removeFirst())
            } else {
                onAudioCaptured?.invoke(chunk)
                silenceFrames = if (voiced) 0 else silenceFrames + 1
                if (silenceFrames < END_FRAMES) continue
                active = false
                speechFrames = 0
                synchronized(playbackLock) { userSpeaking = false }
                onSpeechEnded?.invoke()
            }
        }
    }

    private fun hasSpeechEnergy(frame: ByteArray, count: Int, threshold: Int): Boolean {
        val samples = count / 2
        if (samples == 0) return false
        var energy = 0L
        for (index in 0 until samples * 2 step 2) {
            val sample = (frame[index + 1].toInt() shl 8) or (frame[index].toInt() and 0xff)
            energy += sample.toLong() * sample
        }
        return energy >= samples.toLong() * threshold * threshold
    }

    fun playAudio(data: ByteArray) {
        val generation = synchronized(playbackLock) { playbackGeneration }
        var offset = 0
        while (offset < data.size) {
            val written = synchronized(playbackLock) {
                if (!isCapturing || userSpeaking || generation != playbackGeneration) return
                audioTrack?.write(data, offset, data.size - offset, AudioTrack.WRITE_NON_BLOCKING) ?: return
            }
            if (written < 0) return
            if (written == 0) {
                Thread.sleep(4)
            } else {
                offset += written
            }
        }
    }

    fun stopPlayback() = synchronized(playbackLock) {
        playbackGeneration++
        audioTrack?.pause()
        audioTrack?.flush()
        if (isCapturing) audioTrack?.play()
    }

    fun stopCapture() {
        val wasCapturing = isCapturing
        synchronized(playbackLock) {
            isCapturing = false
            userSpeaking = false
            stopPlayback()
            audioTrack?.release()
            audioTrack = null
        }

        if (wasCapturing) audioRecord?.stop()
        if (captureThread != Thread.currentThread()) captureThread?.join(1000)
        captureThread = null
        echoCanceler?.release()
        echoCanceler = null
        audioRecord?.release()
        audioRecord = null
        previousAudioMode?.let { mode ->
            systemAudio.clearCommunicationDevice()
            systemAudio.mode = mode
        }
        previousAudioMode = null
        glassesOutputId = null
        Log.d(TAG, "Audio capture stopped")
    }
}
