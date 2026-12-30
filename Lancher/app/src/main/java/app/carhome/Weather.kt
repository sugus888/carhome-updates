package app.carhome

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

/** Any part may be missing; a missing part is not shown. */
data class Weather(val tempC: Double? = null, val code: Int? = null, val rainPct: Int? = null, val pm25: Double? = null)

/** Weather from Open-Meteo: free, no key. Only the position, rounded to about 11 km, is sent. */
object WeatherSource {
    val now = MutableStateFlow<Weather?>(null)
    private const val EVERY_MS = 15 * 60_000L

    /** How long an answer still counts when no newer one can be had. */
    private const val KEEP_MS = 60 * 60_000L
    @Volatile private var from = 0L

    /** When nothing could be reached, e.g. the phone's hotspot is not up yet. */
    private const val RETRY_MS = 5 * 60_000L
    @Volatile private var nextAt = 0L

    /** Safe to call often; it asks the network only when the last answer is old. */
    fun refresh(lat: Double, lon: Double) {
        if (SystemClock.elapsedRealtime() < nextAt) return
        nextAt = SystemClock.elapsedRealtime() + EVERY_MS
        thread {
            now.value = try {
                val forecast = parseForecast(get(forecastUrl(lat, lon)))
                val air = runCatching { parsePm25(get(airUrl(lat, lon))) }.getOrNull()
                from = SystemClock.elapsedRealtime()
                forecast.copy(pm25 = air)
            } catch (e: IOException) {
                nextAt = SystemClock.elapsedRealtime() + RETRY_MS
                now.value.takeIf { SystemClock.elapsedRealtime() - from < KEEP_MS }
            }
        }
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        // The standard value would give away the make and model of the box
        c.setRequestProperty("User-Agent", "weather-client")
        // An error reply still counts as an answer, so the server is not asked again early
        return try {
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
        } finally {
            c.disconnect()
        }
    }
}

private fun place(lat: Double, lon: Double) = "latitude=%.1f&longitude=%.1f".format(Locale.ROOT, lat, lon)

fun forecastUrl(lat: Double, lon: Double) =
    "https://api.open-meteo.com/v1/forecast?${place(lat, lon)}&current=temperature_2m,weather_code&hourly=precipitation_probability&forecast_hours=4"

fun airUrl(lat: Double, lon: Double) = "https://air-quality-api.open-meteo.com/v1/air-quality?${place(lat, lon)}&current=pm2_5"

/** The replies are flat and their unit blocks hold only text, so a number after the name is always the value. */
private fun number(json: String, name: String) =
    Regex("\"$name\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(json)?.groupValues?.get(1)?.toDouble()

private fun numbers(json: String, name: String): List<Double> =
    Regex("\"$name\"\\s*:\\s*\\[([^\\]]*)]").find(json)?.groupValues?.get(1).orEmpty().split(',').mapNotNull { it.trim().toDoubleOrNull() }

/** Rain is the highest chance over the hours asked for. */
fun parseForecast(json: String) = Weather(
    tempC = number(json, "temperature_2m"),
    code = number(json, "weather_code")?.toInt(),
    rainPct = numbers(json, "precipitation_probability").maxOrNull()?.toInt(),
)

fun parsePm25(json: String): Double? = number(json, "pm2_5")

/** Thai words for the WMO weather codes that Open-Meteo uses. */
fun skyText(code: Int): String? = when (code) {
    0 -> "ฟ้าแจ่มใส"
    1 -> "ฟ้าโปร่ง"
    2 -> "มีเมฆบางส่วน"
    3 -> "เมฆมาก"
    45, 48 -> "หมอก"
    in 51..57 -> "ฝนปรอย"
    61, 66, 80 -> "ฝนเล็กน้อย"
    63, 81 -> "ฝนปานกลาง"
    65, 67, 82 -> "ฝนหนัก"
    in 71..77, 85, 86 -> "หิมะ"
    in 95..99 -> "ฝนฟ้าคะนอง"
    else -> null
}

fun skyIcon(code: Int?, night: Boolean): Int = when (code) {
    0, 1 -> if (night) R.drawable.ic_moon else R.drawable.ic_sun
    in 51..67, in 80..82 -> R.drawable.ic_cloud_rain
    in 95..99 -> R.drawable.ic_cloud_storm
    else -> R.drawable.ic_cloud
}

/** Step 0 to 4 on the Thai PM2.5 scale: very good, good, moderate, starting to affect health, harmful. */
fun pmStep(pm25: Double): Int = when {
    pm25 <= 15 -> 0
    pm25 <= 25 -> 1
    pm25 <= 37.5 -> 2
    pm25 <= 75 -> 3
    else -> 4
}
