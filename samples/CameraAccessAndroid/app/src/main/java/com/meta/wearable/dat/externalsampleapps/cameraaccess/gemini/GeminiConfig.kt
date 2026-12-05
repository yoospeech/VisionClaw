package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object GeminiConfig {
    const val INPUT_AUDIO_SAMPLE_RATE = 16000
    const val OUTPUT_AUDIO_SAMPLE_RATE = 24000
    const val AUDIO_CHANNELS = 1
    const val AUDIO_BITS_PER_SAMPLE = 16

    const val VIDEO_FRAME_INTERVAL_MS = 1000L
    const val VIDEO_JPEG_QUALITY = 50

    val systemInstruction: String
        get() = SettingsManager.geminiSystemPrompt

    val openClawHost: String
        get() = SettingsManager.openClawHost

    val openClawPort: Int
        get() = SettingsManager.openClawPort

    val openClawHookToken: String
        get() = SettingsManager.openClawHookToken

    val openClawGatewayToken: String
        get() = SettingsManager.openClawGatewayToken

    val isOpenClawConfigured: Boolean
        get() {
            val host = openClawHost.trim().toHttpUrlOrNull()?.host ?: return false
            val token = openClawGatewayToken.trim()
            return token.isNotEmpty() && token != "YOUR_OPENCLAW_GATEWAY_TOKEN" &&
                !host.startsWith("your_mac_hostname", ignoreCase = true)
        }
}
