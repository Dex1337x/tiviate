package app.tiviate.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Tiviate Mod: the weather beside the clock, from Open-Meteo (free, no account). Where: the town typed in Settings;
 * else the box's own location (Google's network location: not changed by the VPN, which covers only Tiviate);
 * else a guess from the internet connection, taken before the VPN connects and kept.
 */
object Weather {
    data class Now(val temperature: Int, val unit: String, val code: Int, val day: Boolean, val place: String?)

    private val _now = MutableStateFlow<Now?>(null)
    val now: StateFlow<Now?> = _now

    private const val REFRESH_MS = 30 * 60_000L

    /** Keeps [now] fresh while "Show the weather" is on (call once, from the app's scope). */
    suspend fun run(context: Context, http: OkHttpClient, settings: Flow<AppSettings>) {
        settings.map { it.clockWeather to it.weatherTown }.distinctUntilChanged().collectLatest { (on, town) ->
            if (!on) { _now.value = null; return@collectLatest }
            while (true) {
                runCatching { refresh(context, http, town) }
                    .onFailure { EventLog.note("Weather", "No weather: ${it.message}") }
                delay(REFRESH_MS)
            }
        }
    }

    /** Vivate: "auto" (by the box's country), "C" or "F". */
    fun unit(context: Context): String = context.getSharedPreferences("vivate_weather", Context.MODE_PRIVATE).getString("unit", "auto") ?: "auto"
    fun setUnit(context: Context, unit: String) = context.getSharedPreferences("vivate_weather", Context.MODE_PRIVATE).edit().putString("unit", unit).apply()

    /** Fetches it again now (after the unit changed). */
    suspend fun refreshNow(context: Context, http: OkHttpClient, town: String?) { runCatching { refresh(context, http, town) } }

    private suspend fun refresh(context: Context, http: OkHttpClient, town: String?) = withContext(Dispatchers.IO) {
        val place = locate(context, http, town) ?: return@withContext
        val fahrenheit = when (unit(context)) { "F" -> true; "C" -> false; else -> Locale.getDefault().country in setOf("US", "LR", "MM") }
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}" +
            "&current=temperature_2m,weather_code,is_day" + (if (fahrenheit) "&temperature_unit=fahrenheit" else "")
        val o = JSONObject(get(http, url)).getJSONObject("current")
        _now.value = Now(
            Math.round(o.getDouble("temperature_2m")).toInt(), if (fahrenheit) "°F" else "°C",
            o.optInt("weather_code"), o.optInt("is_day", 1) == 1, place.name,
        )
    }

    private data class Place(val lat: Double, val lon: Double, val name: String?)

    private fun prefs(context: Context) = context.getSharedPreferences("tiviate_mod_weather", Context.MODE_PRIVATE)

    private suspend fun locate(context: Context, http: OkHttpClient, town: String?): Place? {
        // 1. The town typed in Settings.
        if (!town.isNullOrBlank()) {
            val p = prefs(context)
            if (p.getString("town", null) == town) return Place(p.getFloat("town_lat", 0f).toDouble(), p.getFloat("town_lon", 0f).toDouble(), p.getString("town_name", town))
            val r = JSONObject(get(http, "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&name=" + URLEncoder.encode(town, "UTF-8")))
                .optJSONArray("results")?.optJSONObject(0) ?: return null
            val place = Place(r.getDouble("latitude"), r.getDouble("longitude"), r.optString("name", town))
            p.edit().putString("town", town).putFloat("town_lat", place.lat.toFloat()).putFloat("town_lon", place.lon.toFloat()).putString("town_name", place.name).apply()
            return place
        }
        // 2. The box's own location.
        boxLocation(context)?.let { return Place(it.latitude, it.longitude, null) }
        // 3. The internet connection's (taken while the VPN was off).
        rememberConnection(context, http)
        val p = prefs(context)
        if (!p.contains("ip_lat")) return null
        return Place(p.getFloat("ip_lat", 0f).toDouble(), p.getFloat("ip_lon", 0f).toDouble(), p.getString("ip_city", null))
    }

    /**
     * Notes where the internet connection is, unless the VPN is on (it would say the VPN's country). The app calls
     * this before connecting the VPN; it is looked up again twice a day while the VPN is off.
     */
    suspend fun rememberConnection(context: Context, http: OkHttpClient) = withContext(Dispatchers.IO) {
        val vpn = app.tiviate.vpn.PiaVpn.status.value.state
        if (vpn == app.tiviate.vpn.PiaVpn.State.ON || vpn == app.tiviate.vpn.PiaVpn.State.CONNECTING) return@withContext
        val p = prefs(context)
        if (System.currentTimeMillis() - p.getLong("ip_at", 0) < 12 * 3_600_000L) return@withContext
        runCatching {
            val o = JSONObject(get(http, "https://get.geojs.io/v1/ip/geo.json"))
            val lat = o.optString("latitude").toDoubleOrNull() ?: return@runCatching
            val lon = o.optString("longitude").toDoubleOrNull() ?: return@runCatching
            p.edit().putFloat("ip_lat", lat.toFloat()).putFloat("ip_lon", lon.toFloat()).putString("ip_city", o.optString("city").ifBlank { null })
                .putLong("ip_at", System.currentTimeMillis()).apply()
        }
    }

    fun locationAllowed(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Suppress("MissingPermission")
    private suspend fun boxLocation(context: Context): Location? {
        if (!locationAllowed(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        for (p in providers) {
            val last = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            if (last != null && System.currentTimeMillis() - last.time < 24 * 3_600_000L) return last
        }
        if (Build.VERSION.SDK_INT >= 30) {
            for (p in providers.dropLast(1)) {
                if (runCatching { lm.isProviderEnabled(p) }.getOrDefault(false).not()) continue
                val fresh = withTimeoutOrNull(10_000) {
                    kotlinx.coroutines.suspendCancellableCoroutine<Location?> { cont ->
                        val signal = android.os.CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        runCatching {
                            lm.getCurrentLocation(p, signal, context.mainExecutor) { loc -> if (cont.isActive) cont.resumeWith(Result.success(loc)) }
                        }.onFailure { if (cont.isActive) cont.resumeWith(Result.success(null)) }
                    }
                }
                if (fresh != null) return fresh
            }
        }
        return null
    }

    private fun get(http: OkHttpClient, url: String): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            r.body.string()
        }

    /** A small picture for the WMO weather code. */
    fun symbol(code: Int, day: Boolean): String = when (code) {
        0 -> if (day) "☀" else "☾"
        1, 2 -> if (day) "⛅" else "☁"
        3 -> "☁"
        45, 48 -> "🌫"
        in 51..57, in 61..67, in 80..82 -> "🌧"
        in 71..77, 85, 86 -> "🌨"
        in 95..99 -> "⛈"
        else -> "☁"
    }
}
