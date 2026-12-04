package com.meta.wearable.dat.externalsampleapps.cameraaccess.places

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolResult
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class NearbyPlaces(
    private val context: Context,
    private val requestLocationPermission: suspend () -> Boolean,
) {
    companion object {
        private val client = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
    }

    suspend fun search(query: String, openNow: Boolean): ToolResult {
        val textQuery = query.trim()
        if (textQuery.isEmpty()) {
            return ToolResult.Failure("Ask what place or category the user wants to find nearby.")
        }
        if (textQuery.length > 300) {
            return ToolResult.Failure("Ask for a shorter place name or category.")
        }
        val apiKey = SettingsManager.placesApiKey.trim()
        if (apiKey.isEmpty()) {
            return ToolResult.Failure("Add a Google Places API key in Settings under Nearby Places.")
        }
        if (!requestLocationPermission()) {
            return ToolResult.Failure("Phone location permission was not granted. Ask for a neighborhood or station.")
        }
        val location = withTimeoutOrNull(12_000) { currentLocation() }
            ?: return ToolResult.Failure("Phone location is unavailable. Ask for a neighborhood or station.")
        return searchNear(location, apiKey, textQuery, openNow)
    }

    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(): Location? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        if (!manager.isLocationEnabled) return null
        val precise = ContextCompat.checkSelfPermission(context, ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val providers = listOfNotNull(
            LocationManager.FUSED_PROVIDER,
            LocationManager.GPS_PROVIDER.takeIf { precise },
            LocationManager.NETWORK_PROVIDER,
        )
        val provider = providers.firstOrNull(manager::isProviderEnabled) ?: return null
        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                manager.getCurrentLocation(provider, signal, context.mainExecutor) {
                    continuation.resume(it)
                }
            } catch (_: SecurityException) {
                continuation.resume(null)
            } catch (_: IllegalArgumentException) {
                continuation.resume(null)
            }
        }
    }

    private suspend fun searchNear(
        location: Location,
        apiKey: String,
        query: String,
        openNow: Boolean,
    ): ToolResult {
        val radius = if (location.hasAccuracy()) {
            (location.accuracy * 2.0).coerceIn(1500.0, 5000.0)
        } else 1500.0
        val payload = JSONObject()
            .put("textQuery", query)
            .put("pageSize", 10)
            .put("rankPreference", "DISTANCE")
            .put("languageCode", Locale.getDefault().language)
            .put("locationBias", JSONObject().put("circle", JSONObject()
                .put("center", JSONObject()
                    .put("latitude", location.latitude)
                    .put("longitude", location.longitude))
                .put("radius", radius)))
        if (openNow) payload.put("openNow", true)

        val request = try {
            val packageInfo = context.packageManager.getPackageInfo(
                context.packageName, PackageManager.GET_SIGNING_CERTIFICATES,
            )
            val signature = packageInfo.signingInfo?.apkContentsSigners?.firstOrNull()
                ?: return ToolResult.Failure("Could not identify the app for Google Places.")
            val certificate = MessageDigest.getInstance("SHA-1").digest(signature.toByteArray())
                .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            Request.Builder()
                .url("https://places.googleapis.com/v1/places:searchText")
                .header("X-Goog-Api-Key", apiKey)
                .header("X-Android-Package", context.packageName)
                .header("X-Android-Cert", certificate)
                .header(
                    "X-Goog-FieldMask",
                    "places.displayName,places.formattedAddress,places.location,places.currentOpeningHours.openNow",
                )
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
        } catch (_: PackageManager.NameNotFoundException) {
            return ToolResult.Failure("Could not identify the app for Google Places.")
        } catch (_: IllegalArgumentException) {
            return ToolResult.Failure("Check the Google Places API key in Settings.")
        }

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(ToolResult.Failure("Could not reach Google Places."))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = response.use {
                        try {
                            when (it.code) {
                                200 -> parsePlaces(it.body?.string().orEmpty(), location, radius)
                                401, 403 -> ToolResult.Failure(
                                    "Google Places authorization failed. Check the API key, Places API (New), and billing.",
                                )
                                429 -> ToolResult.Failure("Google Places quota was exceeded.")
                                else -> ToolResult.Failure("Google Places request failed (HTTP ${it.code}).")
                            }
                        } catch (_: IOException) {
                            ToolResult.Failure("Could not read the Google Places response.")
                        } catch (_: JSONException) {
                            ToolResult.Failure("Google Places returned an invalid response.")
                        }
                    }
                    continuation.resume(result)
                }
            })
        }
    }

    private fun parsePlaces(body: String, origin: Location, radius: Double): ToolResult {
        val places = JSONObject(body).optJSONArray("places") ?: JSONArray()
        val results = mutableListOf<Pair<Float, JSONObject>>()
        for (index in 0 until places.length()) {
            val place = places.optJSONObject(index) ?: continue
            val name = place.optJSONObject("displayName")?.optString("text").orEmpty()
            if (name.isBlank()) continue
            val result = JSONObject().put("name", name)
            val address = place.optString("formattedAddress")
            if (address.isNotBlank()) result.put("address", address)
            place.optJSONObject("currentOpeningHours")?.opt("openNow")?.let { open ->
                if (open is Boolean) result.put("open_now", open)
            }
            val point = place.optJSONObject("location")
            val latitude = point?.optDouble("latitude") ?: Double.NaN
            val longitude = point?.optDouble("longitude") ?: Double.NaN
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) continue
            val distance = FloatArray(1)
            Location.distanceBetween(origin.latitude, origin.longitude, latitude, longitude, distance)
            if (distance[0] > radius) continue
            result.put("approximate_straight_line_distance_m", distance[0].roundToInt())
            results.add(distance[0] to result)
        }
        val nearest = JSONArray()
        results.sortedBy { it.first }.take(3).forEach { nearest.put(it.second) }
        return ToolResult.Success(JSONObject().put("places", nearest).toString())
    }
}
