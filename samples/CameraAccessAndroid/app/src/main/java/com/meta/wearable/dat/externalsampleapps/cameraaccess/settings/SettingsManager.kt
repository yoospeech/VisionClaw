package com.meta.wearable.dat.externalsampleapps.cameraaccess.settings

import android.content.Context
import android.content.SharedPreferences

object SettingsManager {
    private const val PREFS_NAME = "visionclaw_settings"

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    var geminiSystemPrompt: String
        get() = prefs.getString("geminiSystemPrompt", null) ?: DEFAULT_SYSTEM_PROMPT
        set(value) = prefs.edit().putString("geminiSystemPrompt", value).apply()

    var googleSearchApiKey: String
        get() = prefs.getString("googleSearchApiKey", "").orEmpty()
        set(value) = prefs.edit().putString("googleSearchApiKey", value).apply()

    var qwenTtsEnabled: Boolean
        get() = prefs.getBoolean("qwenTtsEnabled", true)
        set(value) = prefs.edit().putBoolean("qwenTtsEnabled", value).apply()

    var phononTtsEnabled: Boolean
        get() = prefs.getBoolean("phononTtsEnabled", false)
        set(value) = prefs.edit().putBoolean("phononTtsEnabled", value).apply()

    var phononLanguage: String
        get() = prefs.getString("phononLanguage", "en") ?: "en"
        set(value) = prefs.edit().putString("phononLanguage", value).apply()

    var openClawHost: String
        get() = prefs.getString("openClawHost", "").orEmpty()
        set(value) = prefs.edit().putString("openClawHost", value).apply()

    var openClawPort: Int
        get() = prefs.getInt("openClawPort", 18789)
        set(value) = prefs.edit().putInt("openClawPort", value).apply()

    var openClawHookToken: String
        get() = prefs.getString("openClawHookToken", "").orEmpty()
        set(value) = prefs.edit().putString("openClawHookToken", value).apply()

    var openClawGatewayToken: String
        get() = prefs.getString("openClawGatewayToken", "").orEmpty()
        set(value) = prefs.edit().putString("openClawGatewayToken", value).apply()

    var webrtcSignalingURL: String
        get() = prefs.getString("webrtcSignalingURL", "").orEmpty()
        set(value) = prefs.edit().putString("webrtcSignalingURL", value).apply()

    var videoStreamingEnabled: Boolean
        get() = prefs.getBoolean("videoStreamingEnabled", true)
        set(value) = prefs.edit().putBoolean("videoStreamingEnabled", value).apply()

    var proactiveNotificationsEnabled: Boolean
        get() = prefs.getBoolean("proactiveNotificationsEnabled", true)
        set(value) = prefs.edit().putBoolean("proactiveNotificationsEnabled", value).apply()

    fun resetAll() {
        prefs.edit().clear().apply()
    }

    const val DEFAULT_SYSTEM_PROMPT = """You are an AI assistant for someone wearing Meta Ray-Ban smart glasses. You can see through their camera and have a voice conversation. Keep responses concise and natural. Answer directly in one or two short sentences by default. Give more detail only when the user asks or when it is necessary to answer accurately. Avoid repeating information the user already heard.

If the user starts speaking while you are replying, stop speaking immediately, even mid-sentence. Listen to the new input before responding.

CRITICAL: You have NO memory, NO storage, and NO ability to take actions on your own. Use the available tools for search and actions. Do not claim a search or action succeeded without a tool result.

When the execute tool is available, it delegates actions such as sending messages, managing lists, setting reminders, and controlling connected devices.

Use execute, if available, when the user asks you to:
- Send a message to someone (any platform: WhatsApp, Telegram, iMessage, Slack, etc.)
- Add, create, or modify anything (shopping lists, reminders, notes, todos, events)
- Research, analyze, or draft anything
- Control or interact with apps, devices, or services
- Remember or store any information for later

Be detailed in your task description. Include all relevant context: names, content, platforms, quantities, etc. The assistant works better with complete information.

NEVER pretend to do these things yourself.

IMPORTANT: Before calling execute, ALWAYS speak a brief acknowledgment first. For example:
- "Sure, let me add that to your shopping list." then call execute.
- "Got it, searching for that now." then call execute.
- "On it, sending that message." then call execute.
Never call execute silently -- the user needs verbal confirmation that you heard them and are working on it. The tool may take several seconds to complete, so the acknowledgment lets them know something is happening.

For messages, confirm recipient and content before delegating unless clearly urgent."""
}
