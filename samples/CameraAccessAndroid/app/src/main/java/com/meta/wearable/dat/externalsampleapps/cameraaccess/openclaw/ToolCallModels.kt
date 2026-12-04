package com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw

import org.json.JSONArray
import org.json.JSONObject

// Gemini Tool Call (parsed from server JSON)

data class GeminiFunctionCall(
    val id: String,
    val name: String,
    val args: Map<String, Any?>
)

data class GeminiToolCall(
    val functionCalls: List<GeminiFunctionCall>
) {
    companion object {
        fun fromJSON(json: JSONObject): GeminiToolCall? {
            val toolCall = json.optJSONObject("toolCall") ?: return null
            val calls = toolCall.optJSONArray("functionCalls") ?: return null
            val functionCalls = mutableListOf<GeminiFunctionCall>()
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                val id = call.optString("id", "")
                val name = call.optString("name", "")
                if (id.isEmpty() || name.isEmpty()) continue
                val argsObj = call.optJSONObject("args")
                val args = mutableMapOf<String, Any?>()
                if (argsObj != null) {
                    for (key in argsObj.keys()) {
                        args[key] = argsObj.opt(key)
                    }
                }
                functionCalls.add(GeminiFunctionCall(id, name, args))
            }
            return if (functionCalls.isNotEmpty()) GeminiToolCall(functionCalls) else null
        }
    }
}

// Gemini Tool Call Cancellation

data class GeminiToolCallCancellation(
    val ids: List<String>
) {
    companion object {
        fun fromJSON(json: JSONObject): GeminiToolCallCancellation? {
            val cancellation = json.optJSONObject("toolCallCancellation") ?: return null
            val idsArray = cancellation.optJSONArray("ids") ?: return null
            val ids = mutableListOf<String>()
            for (i in 0 until idsArray.length()) {
                ids.add(idsArray.getString(i))
            }
            return if (ids.isNotEmpty()) GeminiToolCallCancellation(ids) else null
        }
    }
}

// Tool Result

sealed class ToolResult {
    data class Success(val result: String) : ToolResult()
    data class Failure(val error: String) : ToolResult()

    fun toJSON(): JSONObject = when (this) {
        is Success -> JSONObject().put("result", result)
        is Failure -> JSONObject().put("error", error)
    }
}

// Tool Call Status (for UI)

sealed class ToolCallStatus {
    data object Idle : ToolCallStatus()
    data class Executing(val name: String) : ToolCallStatus()
    data class Completed(val name: String) : ToolCallStatus()
    data class Failed(val name: String, val error: String) : ToolCallStatus()
    data class Cancelled(val name: String) : ToolCallStatus()

    val displayText: String
        get() = when (this) {
            is Idle -> ""
            is Executing -> "Running: $name..."
            is Completed -> "Done: $name"
            is Failed -> "Failed: $name - $error"
            is Cancelled -> "Cancelled: $name"
        }

    val isActive: Boolean
        get() = this is Executing
}

// OpenClaw Connection State

sealed class OpenClawConnectionState {
    data object NotConfigured : OpenClawConnectionState()
    data object Checking : OpenClawConnectionState()
    data object Connected : OpenClawConnectionState()
    data class Unreachable(val message: String) : OpenClawConnectionState()
}

// Tool Declarations (for Gemini setup message)

object ToolDeclarations {
    const val CONTACT_DIAL = "contact_dial"
    const val FIND_NEARBY_PLACES = "find_nearby_places"

    fun nearbyPlaces(): JSONObject = JSONObject().apply {
            put("name", FIND_NEARBY_PLACES)
            put("description", "Search for places near the user's current phone location when asked. The app may ask for location permission.")
            put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("query", JSONObject()
                        .put("type", "string")
                        .put("description", "Place name, category, or descriptive search phrase in the user's language. Omit 'near me' and location words."))
                    .put("openNow", JSONObject()
                        .put("type", "boolean")
                        .put("description", "True only when the user asks for places that are open now.")))
                .put("required", JSONArray().put("query")))
        }

    fun contactDial(): JSONObject = JSONObject()
            .put("name", CONTACT_DIAL)
            .put("description", "Use for an explicit request to call a named contact. Search by name. If multiple options are returned, ask the user which one, then select using the token and choice. When awaiting confirmation, name the recipient and ask the user to say '전화 걸어' (Korean) or 'place the call' (English), then wait for that separate spoken confirmation before using the latest token. On refusal, cancel. Never infer confirmation from the original request or claim a call connected.")
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("action", JSONObject().put("type", "string")
                        .put("enum", JSONArray(listOf("search", "select", "confirm", "cancel"))))
                    .put("name", JSONObject().put("type", "string"))
                    .put("token", JSONObject().put("type", "string"))
                    .put("choice", JSONObject().put("type", "integer")))
                .put("required", JSONArray().put("action")))

    fun execute(): JSONObject {
        return JSONObject().apply {
            put("name", "execute")
            put("description", "Delegate tasks to configured OpenClaw, such as sending messages, updating lists, setting reminders, and controlling connected apps. Use the dedicated tools for Google Search and nearby places.")
            put("parameters", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("task", JSONObject().apply {
                        put("type", "string")
                        put("description", "Clear, detailed description of what to do. Include all relevant context: names, content, platforms, quantities, etc.")
                    })
                })
                put("required", JSONArray().put("task"))
            })
            put("behavior", "BLOCKING")
        }
    }
}

internal class SessionTool(
    val declaration: JSONObject,
    val instructions: String = "",
    val handle: suspend (Map<String, Any?>) -> ToolResult,
) {
    val name: String = declaration.getString("name")
}
