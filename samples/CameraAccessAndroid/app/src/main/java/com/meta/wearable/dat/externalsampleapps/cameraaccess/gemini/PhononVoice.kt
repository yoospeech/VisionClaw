package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech

internal object PhononVoice {
    const val packageName = "ai.gradium.phonon.tts"
    val languages = linkedMapOf(
        "en" to "English",
        "fr" to "French",
        "de" to "German",
        "es" to "Spanish",
        "pt" to "Portuguese",
    )

    @Suppress("DEPRECATION")
    fun isInstalled(context: Context): Boolean = context.packageManager.queryIntentServices(
        Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).setPackage(packageName), 0,
    ).isNotEmpty()
}
