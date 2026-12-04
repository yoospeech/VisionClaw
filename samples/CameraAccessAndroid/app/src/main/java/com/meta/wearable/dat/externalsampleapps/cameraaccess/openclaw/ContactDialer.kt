package com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.meta.wearable.dat.externalsampleapps.cameraaccess.MainActivity
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class ContactDialer(private val activity: MainActivity) {
    private data class Candidate(val name: String, val number: String, val label: String)
    private data class Pending(
        val token: String,
        val expiresAt: Long,
        val candidates: List<Candidate>,
    )

    private var pending: Pending? = null

    suspend fun handle(args: Map<String, Any?>): ToolResult {
        return when (args["action"]) {
            "search" -> search(args["name"] as? String ?: "")
            "select" -> select(args["token"], (args["choice"] as? Number)?.toInt())
            "confirm" -> confirm(args["token"])
            "cancel" -> {
                pending = null
                ToolResult.Success("Phone request canceled.")
            }
            else -> ToolResult.Failure("Invalid phone action.")
        }
    }

    private suspend fun search(name: String): ToolResult {
        pending = null
        val query = name.trim()
        if (query.isEmpty() || query.length > 100) return ToolResult.Failure("Ask for a contact name.")
        if (!activity.requestContactsPermission()) {
            return ToolResult.Failure("Contacts permission is required. Allow it in Android app settings.")
        }
        val encoded = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(query))
        val candidates = try {
            withContext(Dispatchers.IO) {
                val found = linkedSetOf<Candidate>()
                activity.contentResolver.query(
                    encoded,
                    arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL),
                    null, null, Phone.DISPLAY_NAME,
                )?.use { cursor ->
                    while (cursor.moveToNext() && found.size <= 5) {
                        val number = cursor.getString(1)?.filter { it.isDigit() || it == '+' }.orEmpty()
                        if (number.isBlank() || number == "+") continue
                        val label = Phone.getTypeLabel(activity.resources, cursor.getInt(2), cursor.getString(3))
                        found.add(Candidate(cursor.getString(0).orEmpty(), number, label.toString()))
                    }
                }
                found.toList()
            }
        } catch (_: SecurityException) {
            return ToolResult.Failure("Contacts permission is unavailable.")
        }
        if (candidates.isEmpty()) return ToolResult.Failure("No matching contact with a phone number.")
        if (candidates.size > 5) return ToolResult.Failure("Too many matches. Ask for a more specific name.")
        return stage(candidates)
    }

    private fun stage(candidates: List<Candidate>): ToolResult {
        val token = UUID.randomUUID().toString()
        pending = Pending(token, SystemClock.elapsedRealtime() + 60_000, candidates)
        val options = JSONArray()
        candidates.forEachIndexed { index, candidate ->
            options.put(JSONObject()
                .put("choice", index + 1)
                .put("name", candidate.name)
                .put("label", candidate.label)
                .put("last_four", candidate.number.takeLast(4)))
        }
        return ToolResult.Success(JSONObject()
            .put("status", if (candidates.size == 1) "await_confirmation" else "await_selection")
            .put("token", token)
            .put("options", options)
            .toString())
    }

    private fun select(token: Any?, choice: Int?): ToolResult {
        val request = activeRequest(token)
            ?: return ToolResult.Failure("Phone request expired. Search again.")
        val candidate = choice?.takeIf { it in 1..request.candidates.size }
            ?.let { request.candidates[it - 1] }
            ?: return ToolResult.Failure("Ask which listed contact or number the user wants.")
        return stage(listOf(candidate))
    }

    private fun confirm(token: Any?): ToolResult {
        val request = activeRequest(token)
            ?: return ToolResult.Failure("Phone request expired. Search again.")
        val candidate = request.candidates.singleOrNull()
            ?: return ToolResult.Failure("Select a contact first.")
        pending = null
        return try {
            activity.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", candidate.number, null)))
            ToolResult.Success("Phone dialer opened. The user can press Call.")
        } catch (_: ActivityNotFoundException) {
            ToolResult.Failure("No phone app is available.")
        } catch (_: SecurityException) {
            ToolResult.Failure("Android did not allow the phone app to open.")
        }
    }

    private fun activeRequest(token: Any?): Pending? = pending?.takeIf {
        it.token == token && SystemClock.elapsedRealtime() < it.expiresAt
    }
}
