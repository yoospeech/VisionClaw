package com.meta.wearable.dat.externalsampleapps.cameraaccess.places

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolResult
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.FormBody
import org.json.JSONArray

class NearbyPlaces(
    private val context: Context,
    private val requestLocationPermission: suspend () -> Boolean,
) {
    private val client = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()

    suspend fun weather(city: String): ToolResult {
        val name = city.trim()
        if (name.length > 100) return ToolResult.Failure("Ask for a shorter city name.")
        if (name.isEmpty() && !requestLocationPermission()) {
            return ToolResult.Failure("Phone location permission was not granted. Ask for a city name.")
        }
        val location = if (name.isEmpty()) withTimeoutOrNull(12_000) { currentLocation() } else null
        if (name.isEmpty() && location == null) {
            return ToolResult.Failure("Phone location is unavailable. Ask for a city name.")
        }
        return withContext(Dispatchers.IO) {
            try {
                val coordinates = location?.let { it.latitude to it.longitude } ?: cityCoordinates(name)
                    ?: return@withContext ToolResult.Failure("City could not be found. Ask for the city and region.")
                val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
                    .addQueryParameter("latitude", coordinates.first.toString())
                    .addQueryParameter("longitude", coordinates.second.toString())
                    .addQueryParameter("current", "temperature_2m,apparent_temperature,weather_code,precipitation")
                    .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min,precipitation_probability_max")
                    .addQueryParameter("forecast_days", "1")
                    .addQueryParameter("timezone", "auto")
                    .build()
                val data = readJson(Request.Builder().url(url).build())
                val current = data.getJSONObject("current")
                val today = data.getJSONObject("daily")
                ToolResult.Success(JSONObject()
                    .put("location", name.ifEmpty { "current phone location" })
                    .put("current", current)
                    .put("current_units", data.getJSONObject("current_units"))
                    .put("today", today)
                    .put("daily_units", data.getJSONObject("daily_units"))
                    .put("source", "Open-Meteo (https://open-meteo.com/)")
                    .toString())
            } catch (_: IOException) {
                ToolResult.Failure("The weather service could not be reached. Ask the user to try again.")
            } catch (_: JSONException) {
                ToolResult.Failure("The weather service did not return current conditions.")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun cityCoordinates(city: String): Pair<Double, Double>? {
        if (!Geocoder.isPresent()) return null
        return Geocoder(context, Locale.getDefault()).getFromLocationName(city, 1)
            ?.firstOrNull()?.let { it.latitude to it.longitude }
    }

    private fun readJson(request: Request): JSONObject = client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        JSONObject(response.body?.string() ?: throw IOException("Empty response"))
    }

    suspend fun search(query: String, openNow: Boolean, category: String): ToolResult {
        val textQuery = query.trim()
        if (textQuery.isEmpty()) {
            return ToolResult.Failure("Ask what place or category the user wants to find nearby.")
        }
        if (textQuery.length > 300) {
            return ToolResult.Failure("Ask for a shorter place name or category.")
        }
        if (!requestLocationPermission()) {
            return ToolResult.Failure("Phone location permission was not granted. Ask for a neighborhood or station.")
        }
        val location = withTimeoutOrNull(12_000) { currentLocation() }
            ?: return ToolResult.Failure("Phone location is unavailable. Ask for a neighborhood or station.")

        return withContext(Dispatchers.IO) {
            val area = localArea(location)
            val name = textQuery.map { if (it in "\\.^$|?*+()[]{}") "\\$it" else it.toString() }.joinToString("")
            val tag = categories[category]
            val predicate = if (tag == null) "[~\"^name(:ko|:en)?$\"~${JSONObject.quote(name)},i]"
                else "[${tag.first}=${tag.second}][name]"
            val statement = "[out:json][timeout:6];nwr(around:2000,${location.latitude},${location.longitude})$predicate;out center 80;"
            val places = try {
                val elements = nearbyResults(statement)
                (0 until elements.length()).mapNotNull { index ->
                    val item = elements.optJSONObject(index) ?: return@mapNotNull null
                    val tags = item.optJSONObject("tags") ?: return@mapNotNull null
                    val placeName = tags.optString("name:ko").ifBlank { tags.optString("name") }
                    if (placeName.isBlank()) return@mapNotNull null
                    val point = item.optJSONObject("center") ?: item
                    val latitude = point.optDouble("lat")
                    val longitude = point.optDouble("lon")
                    if (!latitude.isFinite() || !longitude.isFinite()) return@mapNotNull null
                    val distance = FloatArray(1)
                    Location.distanceBetween(location.latitude, location.longitude, latitude, longitude, distance)
                    val street = listOf(tags.optString("addr:street"), tags.optString("addr:housenumber"))
                        .filter(String::isNotBlank).joinToString(" ")
                    distance[0].toInt() to JSONObject().put("name", placeName)
                        .put("distance_m", distance[0].toInt())
                        .put("address", tags.optString("addr:full").ifBlank { street })
                        .put("listed_opening_hours", tags.optString("opening_hours"))
                }.sortedBy { it.first }.map { it.second }.distinctBy { it.optString("name") }.take(5)
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            }
            ToolResult.Success(JSONObject()
                .put("search_area", area ?: JSONObject.NULL)
                .put("places", JSONArray(places.orEmpty()))
                .put("lookup_status", if (places == null) "unavailable" else "completed")
                .put("open_now_verified", false)
                .put("open_now_requested", openNow)
                .put("source", "© OpenStreetMap contributors (https://www.openstreetmap.org/copyright)")
                .toString())
        }
    }

    suspend fun searchArea(): ToolResult {
        if (!requestLocationPermission()) return ToolResult.Failure("Phone location permission was not granted.")
        val location = withTimeoutOrNull(12_000) { currentLocation() }
            ?: return ToolResult.Failure("Phone location is unavailable.")
        val area = withContext(Dispatchers.IO) { localArea(location) }
            ?: return ToolResult.Failure("Could not identify the current neighborhood.")
        return ToolResult.Success(area)
    }

    companion object {
        internal val categories = mapOf(
            "cafe" to ("amenity" to "cafe"),
            "restaurant" to ("amenity" to "restaurant"),
            "pharmacy" to ("amenity" to "pharmacy"),
            "hospital" to ("amenity" to "hospital"),
            "convenience" to ("shop" to "convenience"),
            "supermarket" to ("shop" to "supermarket"),
            "fuel" to ("amenity" to "fuel"),
            "parking" to ("amenity" to "parking"),
            "toilets" to ("amenity" to "toilets"),
            "station" to ("railway" to "station"),
            "hotel" to ("tourism" to "hotel"),
        )
    }

    private fun nearbyResults(statement: String): JSONArray {
        val form = FormBody.Builder().add("data", statement).build()
        for (endpoint in listOf("https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter")) {
            val request = Request.Builder().url(endpoint)
                .header("Accept", "application/json")
                .header("User-Agent", "VisionClaw Android")
                .post(form)
                .build()
            try {
                val data = readJson(request)
                if (!data.has("remark")) return data.getJSONArray("elements")
            } catch (_: IOException) {
                // The other public instance can still answer.
            } catch (_: JSONException) {
                // Some public instances send HTML when overloaded.
            }
        }
        throw IOException("Nearby place lookup is unavailable")
    }

    @Suppress("DEPRECATION")
    private fun localArea(location: Location): String? {
        if (!Geocoder.isPresent()) return null
        return try {
            val address = Geocoder(context, Locale.getDefault())
                .getFromLocation(location.latitude, location.longitude, 1)
                ?.firstOrNull() ?: return null
            listOfNotNull(address.adminArea, address.locality, address.subAdminArea, address.subLocality)
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .joinToString(" ")
                .ifBlank { null }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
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
}
