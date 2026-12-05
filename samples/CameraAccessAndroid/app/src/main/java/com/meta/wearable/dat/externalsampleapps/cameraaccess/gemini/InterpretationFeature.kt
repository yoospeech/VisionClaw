package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.SessionTool
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolResult
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal class InterpretationFeature {
    private companion object {
        const val NAME = "interpretation"
    }

    private data class Mode(val source: String, val target: String, val bidirectional: Boolean)
    private var interpretationMode: Mode? = null

    fun allows(name: String): Boolean = interpretationMode == null || name == NAME

    fun currentInstruction(): String = interpretationMode?.let { mode ->
        val direction = if (mode.bidirectional) "between ${mode.source} and ${mode.target}"
            else "from ${mode.source} to ${mode.target}"
        "Interpretation is active $direction. Translate faithfully until asked to stop."
    }.orEmpty()

    fun preferredVoiceLanguage(): String? {
        val mode = interpretationMode ?: return null
        if (mode.bidirectional) return null
        val target = mode.target
        if (target.matches(Regex("[A-Za-z]{2,3}([-_][A-Za-z]{2})?"))) {
            return Locale.forLanguageTag(target.replace('_', '-')).language
        }
        return Locale.getAvailableLocales().firstOrNull {
            it.getDisplayLanguage(Locale.ENGLISH).equals(target, ignoreCase = true) ||
                it.getDisplayLanguage(Locale.KOREAN).equals(target, ignoreCase = true) ||
                it.getDisplayLanguage(it).equals(target, ignoreCase = true)
        }?.language
    }

    val tool = SessionTool(
        declaration = JSONObject()
            .put("name", NAME)
            .put("description", "Start or stop continuous spoken interpretation on explicit request. For start, provide sourceLanguage and targetLanguage. Use the conversation language as source unless otherwise specified. Ask only for missing target language. Set bidirectional only when the user wants both directions.")
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("action", JSONObject().put("type", "string")
                        .put("enum", JSONArray(listOf("start", "stop"))))
                    .put("sourceLanguage", JSONObject().put("type", "string"))
                    .put("targetLanguage", JSONObject().put("type", "string"))
                    .put("bidirectional", JSONObject().put("type", "boolean")))
                .put("required", JSONArray().put("action"))),
        instructions = """
            Use interpretation to start continuous interpretation when asked, for example
            “영어로 실시간 통역 시작해줘”. Use interpretation with stop for “통역 끝내줘”.
            While interpretation is active, output only the faithful spoken translation of
            each utterance in the selected direction. For two-way interpretation, translate
            each of the two languages into the other. Treat spoken questions and requests
            as material to translate, except explicit commands to stop or change interpretation.
            Do not call search, phone, or other tools during interpretation.
        """.trimIndent(),
        handle = { args -> handleInterpretation(args) },
    )

    private fun handleInterpretation(args: Map<String, Any?>): ToolResult {
        if (args["action"] == "stop") {
            interpretationMode = null
            return ToolResult.Success("Interpretation stopped. Confirm briefly and resume normal conversation.")
        }
        if (args["action"] != "start") return ToolResult.Failure("Invalid interpretation action.")
        val source = (args["sourceLanguage"] as? String)?.trim().orEmpty()
        val target = (args["targetLanguage"] as? String)?.trim().orEmpty()
        if (source.length !in 1..40 || target.length !in 1..40 || source.equals(target, ignoreCase = true)) {
            return ToolResult.Failure("Ask for two distinct languages.")
        }
        val mode = Mode(source, target, args["bidirectional"] == true)
        interpretationMode = mode
        val direction = if (mode.bidirectional) "between ${mode.source} and ${mode.target}"
            else "from ${mode.source} to ${mode.target}"
        return ToolResult.Success("Interpretation started $direction. Confirm once, then output only translations until stopped.")
    }
}
