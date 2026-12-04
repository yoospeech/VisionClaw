package com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class ToolCallRouter(
    private val bridge: OpenClawBridge,
    private val scope: CoroutineScope,
    private val findNearbyPlaces: suspend (String, Boolean) -> ToolResult,
    private val contactDial: suspend (Map<String, Any?>) -> ToolResult,
) {
    private var closed = false
    private val inFlightJobs = mutableMapOf<String, Job>()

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
                    val result = when (callName) {
                        ToolDeclarations.FIND_NEARBY_PLACES -> findNearbyPlaces(
                            call.args["query"] as? String ?: "",
                            call.args["openNow"] == true,
                        )
                        ToolDeclarations.CONTACT_DIAL -> contactDial(call.args)
                        "execute" -> bridge.delegateTask(
                            task = call.args["task"]?.toString() ?: call.args.toString(),
                            toolName = callName,
                        )
                        else -> ToolResult.Failure("Unknown tool.")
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
