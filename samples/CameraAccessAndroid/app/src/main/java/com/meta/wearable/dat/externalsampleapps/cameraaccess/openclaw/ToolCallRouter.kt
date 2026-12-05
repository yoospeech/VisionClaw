package com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal class ToolCallRouter(
    private val bridge: OpenClawBridge,
    private val scope: CoroutineScope,
    tools: List<SessionTool>,
    private val isToolAllowed: (String) -> Boolean,
) {
    private val handlers = tools.associateBy(SessionTool::name)

    init {
        require(handlers.size == tools.size) { "Duplicate session tool name" }
    }

    private var closed = false
    private val inFlightJobs = mutableMapOf<String, Job>()

    suspend fun execute(name: String, args: Map<String, Any?>): ToolResult {
        if (closed) return ToolResult.Failure("Session ended.")
        if (!isToolAllowed(name)) {
            return ToolResult.Failure("Interpretation is active. Translate the utterance without using other tools.")
        }
        return handlers[name]?.handle?.invoke(args) ?: ToolResult.Failure("Unknown tool.")
    }

    fun handleToolCall(
        call: GeminiFunctionCall,
        sendResponse: (JSONObject) -> Unit
    ) {
        val callId = call.id
        val callName = call.name

        scope.launch {
            if (closed || inFlightJobs.containsKey(callId)) return@launch
            val job = launch(start = CoroutineStart.LAZY) {
                try {
                    val result = if (isToolAllowed(callName)) {
                        handlers[callName]?.handle?.invoke(call.args) ?: ToolResult.Failure("Unknown tool.")
                    } else {
                        ToolResult.Failure("Interpretation is active. Translate the utterance without using other tools.")
                    }
                    if (isActive) sendResponse(buildToolResponse(callId, callName, result))
                } finally {
                    inFlightJobs.remove(callId)
                }
            }
            inFlightJobs[callId] = job
            job.start()
        }
    }

    fun cancelToolCalls(ids: List<String>) {
        scope.launch {
            if (closed) return@launch
            for (id in ids) inFlightJobs[id]?.cancel()
            bridge.setToolCallStatus(ToolCallStatus.Cancelled(ids.firstOrNull() ?: "unknown"))
        }
    }

    fun cancelAll() {
        closed = true
        inFlightJobs.values.toList().forEach { it.cancel() }
        inFlightJobs.clear()
    }

    private fun buildToolResponse(
        callId: String,
        name: String,
        result: ToolResult
    ): JSONObject {
        return JSONObject().apply {
            put("toolResponse", JSONObject().apply {
                put("functionResponses", JSONArray().put(JSONObject().apply {
                    put("id", callId)
                    put("name", name)
                    put("response", result.toJSON())
                }))
            })
        }
    }
}
