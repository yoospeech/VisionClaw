package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolResult
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class GoogleSearchClient {
    private val client = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false).build()

    suspend fun search(key: String, query: String): ToolResult = suspendCancellableCoroutine { continuation ->
        val body = JSONObject()
            .put("model", "gemini-3.5-flash-lite")
            .put("store", false)
            .put("input", "Use Google Search for this request. Answer briefly in the language of the query. " +
                "Cite the sources and say if current facts or opening hours cannot be verified.\n$query")
            .put("tools", JSONArray().put(JSONObject().put("type", "google_search")))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/interactions")
            .header("x-goog-api-key", key)
            .header("Api-Revision", "2026-05-20")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(ToolResult.Failure("Google Search could not be reached. Try again."))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response.use {
                    try {
                        when (it.code) {
                            200 -> parse(JSONObject(it.body?.string().orEmpty()))
                            400, 401, 403 -> ToolResult.Failure("Google Search rejected the request. Check the Gemini API key and project access in Settings.")
                            429 -> ToolResult.Failure("Google Search quota or billing is unavailable. Check the Gemini API project.")
                            else -> ToolResult.Failure("Google Search returned HTTP ${it.code}.")
                        }
                    } catch (_: IOException) {
                        ToolResult.Failure("Google Search disconnected before returning results.")
                    } catch (_: JSONException) {
                        ToolResult.Failure("Google Search returned an unreadable response.")
                    }
                })
            }
        })
    }

    private fun parse(response: JSONObject): ToolResult {
        val answer = mutableListOf<String>()
        val suggestions = mutableListOf<String>()
        val sources = linkedMapOf<String, String>()
        for (step in response.optJSONArray("steps").objects()) {
            when (step.optString("type")) {
                "model_output" -> for (content in step.optJSONArray("content").objects()) {
                    if (content.optString("type") != "text") continue
                    content.optString("text").takeIf(String::isNotBlank)?.let(answer::add)
                    for (citation in content.optJSONArray("annotations").objects()) {
                        if (citation.optString("type") != "url_citation") continue
                        val url = citation.optString("url").toHttpUrlOrNull() ?: continue
                        if (url.isHttps) sources[url.toString()] = citation.optString("title").ifBlank { url.host }
                    }
                }
                "google_search_result" -> for (result in step.optJSONArray("result").objects()) {
                    result.optString("search_suggestions").takeIf(String::isNotBlank)?.let(suggestions::add)
                }
            }
        }
        if (answer.isEmpty() || sources.isEmpty()) {
            return ToolResult.Failure("Google Search returned no answer with verifiable sources.")
        }
        return ToolResult.GoogleSearchAnswer(answer.joinToString("\n"), sources, suggestions)
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
}
