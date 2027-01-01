package app.carhome

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

enum class ThemeMode(val label: String) { AUTO("อัตโนมัติ"), DAY("กลางวัน"), NIGHT("กลางคืน") }

/** A colour to choose, with the shade that reads well on the day screen and on the night one. */
enum class Paint(val day: Long, val night: Long) {
    BLUE(0xFF2B50E0, 0xFF6F8CFF), GREEN(0xFF0B6E63, 0xFF45E0B4), AMBER(0xFF8A5A00, 0xFFF0A030),
    VIOLET(0xFF6A3FC8, 0xFFB08CFF), RED(0xFFE0251B, 0xFFFF3B30), WHITE(0xFFFFFFFF, 0xFFDCE8FF);

    fun of(night: Boolean) = Color(if (night) this.night else day)

    companion object {
        /** Red is missing because it means too fast, and white because it cannot be seen by day. */
        val accents = listOf(BLUE, GREEN, AMBER, VIOLET)
    }
}

enum class Backdrop(val label: String, val day: Int, val night: Int) {
    CITY("เมือง", R.drawable.city_day, R.drawable.city_night),
    MOUNTAIN("ภูเขา", R.drawable.home_day, R.drawable.home_night),

    /** The province the car is in; the city where there is no picture. Offered only on a box that has them. */
    PROVINCE("จังหวัดที่อยู่", R.drawable.city_day, R.drawable.city_night),
}

/** What is shown beside the panel. */
enum class Side { MAP, VIDEO, TRAFFIC, NAV }

/**
 * What stands beside the strip on the map page. With [MAP] the phone's Android Auto, and while there is no phone the map app of
 * this box; with [WEB] a web map instead of that; with [APP] always the app.
 */
enum class RightSide { MAP, APP, WEB }

enum class Slot(val title: String) { MAP("เลือกแอปนำทาง"), PHONE_LINK("เลือกแอป Android Auto / CarPlay"), FAVOURITE("เลือกแอปโปรด"), NAV("เลือกแอปที่เปิดคู่แถบซ้าย"),
    KEY1("เลือกแอปสำหรับปุ่มที่ 1"), KEY2("เลือกแอปสำหรับปุ่มที่ 2"), KEY3("เลือกแอปสำหรับปุ่มที่ 3"), KEY4("เลือกแอปสำหรับปุ่มที่ 4");

    /** Which key at the bottom of the first page this is for; negative for the others. */
    val key get() = ordinal - KEY1.ordinal
}

/** What a key at the bottom of the first page can do besides opening an app. */
enum class HomeKey(val title: String, val icon: Int, val color: Long) {
    PHONE("โทรศัพท์", R.drawable.ic_phone_solid, 0xFF2A9F4E),
    ASSISTANT("ผู้ช่วย", R.drawable.ic_microphone, 0xFF3A4A8C),
    APPS("แอป", R.drawable.ic_layout_grid, 0xFF3C474B),
    LINK("Android Auto", R.drawable.ic_auto, 0xFF1D66AE),
    CAR("ข้อมูลรถ", R.drawable.ic_car, 0xFF37434A),
    NAV("แอปคู่แถบ", R.drawable.ic_map_2, 0xFF1D66AE),
}

data class Config(
    val mapPkg: String = "com.google.android.apps.maps",
    val linkPkg: String? = null,
    /** Set by hand; null follows the map data. */
    val limitKmh: Int? = null,
    val tankLitres: Int = MyCar.TANK_LITRES,
    val cameraSound: Boolean = true,
    val theme: ThemeMode = ThemeMode.AUTO,
    val openMapAtStart: Boolean = false,
    /** Android Auto in the place of the map on the first page; otherwise only beside the strip. */
    val phoneOnHome: Boolean = true,
    val mapWhenMoving: Boolean = true,
    val accent: Paint = Paint.BLUE,
    /** The light under the car. */
    val glow: Paint = Paint.RED,
    val backdrop: Backdrop = Backdrop.CITY,
    val sky: SkyPick = SkyPick.AUTO,
    /** Google's live traffic instead of the offline map on the first page. */
    val traffic: Boolean = false,
    val right: RightSide = RightSide.MAP,
    val plate: Plate = Plate(),
    /** Apps under the strip, by package name. */
    val favourites: List<String> = emptyList(),
    /** The keys at the bottom of the first page: a [HomeKey] by name, or the package of an app. */
    val keys: List<String> = HomeKey.entries.take(HOME_KEYS).map { it.name },
    /** Beeps when the car is too fast, or a lower limit is near. */
    val speedSound: Boolean = true,
    /** Size of what Android Auto draws, in percent of the usual. */
    val phoneSize: Int = 130,
    /** The app for [RightSide.APP]; null for Amap, if it is there. */
    val navPkg: String? = null,
    /** Where the car's own figures come from: "bt:" with an address, "tcp:" with host and port, [Obd.GUESS] or [Obd.DEMO]. */
    val obd: String? = null,
    val gauges: List<List<GaugeSpec>> = listOf(FirstGauges),
    val gaugeFace: GaugeFace = GaugeFace.NIGHT_WHITE,
    /** Sends the diary by itself; see [Report]. Off until switched on, because anybody can install this app. */
    val report: Boolean = false,
    val pet: Pet = Pet(),
)

/** How many keys of one's own the first page has room for. */
const val HOME_KEYS = 4

data class Totals(
    val month: String = "",
    val monthKm: Double = 0.0,
    val odoKm: Double = 0.0,
    val fillOdoKm: Double? = null,
    val kmPerLitre: Double? = null,
)

data class Drive(
    val gps: Boolean = false,
    val speedKmh: Double = 0.0,
    val accel: Double = 0.0,
    val altitude: Double? = null,
    val bearing: Float? = null,
    val accuracyM: Float? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val stillMs: Long = 0,
    val trip: Trip = Trip(),
    /** The highest speed since the car or the app was started; the trip's own one goes on over every stop for fuel. */
    val topKmh: Double = 0.0,
    val roadLimit: Limit? = null,
    /** What the map says, also where the user knows better. */
    val mapLimit: Int? = null,
    val lanes: Lanes? = null,
    /** How the road bends ahead, or the car turns where the map does not say: 1 / radius in metres, positive to the right. */
    val bend: Float = 0f,
    /** How hard the car is turning, positive to the right. */
    val sideG: Float = 0f,
    val lower: LimitAhead? = null,
    /** Straight distance to the closest known camera, so that it shows when the warnings have nothing to warn of. */
    val camera: CameraAhead? = null,
)

/** The limit in force: the one set by hand, otherwise the one from the map. */
fun limitNow(config: Config, drive: Drive): Limit? = config.limitKmh?.let { Limit(it, mine = true) } ?: drive.roadLimit

class CarApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Car.init(this)
    }
}

/** App-wide state, shared by the launcher, the panel, the overlay and the GPS service. */
object Car {
    val config = MutableStateFlow(Config())
    val totals = MutableStateFlow(Totals())
    val drive = MutableStateFlow(Drive())
    val cameras = MutableStateFlow(emptyList<Camera>())
    var signs = emptyList<Sign>()
        private set
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences("car", Context.MODE_PRIVATE)
        Sound.init(context)
        MusicReserve.init(context)
        Diary.init(context)
        Ways.init(context)
        Guide.init(context)
        config.value = readConfig()
        totals.value = readTotals()
        ProvinceArt.init(context)
        // A build for one's own box may bring the plate along. Only once, so that it can still be taken off
        if (!prefs.getBoolean("ownPlate", false)) ownPlate(context)?.let { own ->
            prefs.edit().putBoolean("ownPlate", true).apply()
            if (config.value.plate.number.isEmpty()) edit { it.copy(plate = own) }
        }
        signs = prefs.getStringSet("signs", emptySet())!!.mapNotNull { Sign.parse(it) }
    }

    fun edit(change: (Config) -> Config) {
        config.update(change)
        val c = config.value
        prefs.edit()
            .putString("map", c.mapPkg).putString("link", c.linkPkg)
            .putInt("limit", c.limitKmh ?: 0).putInt("tank", c.tankLitres).putBoolean("camSound", c.cameraSound)
            .putString("theme", c.theme.name)
            .putBoolean("mapFirst", c.openMapAtStart).putBoolean("phoneOnHome", c.phoneOnHome).putBoolean("mapMoving", c.mapWhenMoving)
            .putString("accent", c.accent.name).putString("glow", c.glow.name).putString("backdrop", c.backdrop.name).putString("sky", c.sky.name)
            .putBoolean("traffic", c.traffic).putString("right", c.right.name)
            .putString("plate", c.plate.number).putString("province", c.plate.province)
            .putString("favourites", c.favourites.joinToString(",")).putString("keys", c.keys.joinToString(",")).putBoolean("keysLink", true)
            .putBoolean("speedVoice", c.speedSound).putInt("phoneSize", c.phoneSize).putString("nav", c.navPkg)
            .putString("obd", c.obd).putString("gauges", gaugesText(c.gauges)).putString("dialFace", c.gaugeFace.name)
            .putBoolean("report", c.report)
            .putString("petName", c.pet.name).putString("petKind", c.pet.kind.name).putInt("petAir", c.pet.airC).putBoolean("petTold", c.pet.told).putInt("petAfter", c.pet.afterMin)
            .apply()
    }

    fun choose(slot: Slot, pkg: String) = edit {
        when (slot) {
            Slot.MAP -> it.copy(mapPkg = pkg)
            Slot.PHONE_LINK -> it.copy(linkPkg = pkg)
            Slot.NAV -> it.copy(navPkg = pkg, right = RightSide.APP)
            Slot.FAVOURITE -> it.copy(favourites = (it.favourites + pkg).distinct().take(MAX_FAVOURITES))
            else -> it.copy(keys = it.keys.toMutableList().also { k -> k[slot.key] = pkg })
        }
    }

    fun addDistance(metres: Double) {
        val month = LocalDate.now().toString().take(7)
        totals.update {
            it.copy(
                month = month,
                monthKm = (if (it.month == month) it.monthKm else 0.0) + metres / 1000,
                odoKm = it.odoKm + metres / 1000,
            )
        }
    }

    /** Records a full-tank refuel; economy is known from the second one on. */
    fun refuel(litres: Double) {
        totals.update { t ->
            val economy = t.fillOdoKm?.let { kmPerLitre(t.odoKm - it, litres) }
            t.copy(fillOdoKm = t.odoKm, kmPerLitre = economy ?: t.kmPerLitre)
        }
        save(drive.value.trip)
    }

    /** Works out the economy from the fuel gauge, without waiting for the next refuel. */
    fun readGauge(level: Double) {
        totals.update { t ->
            val since = t.odoKm - (t.fillOdoKm ?: return)
            t.copy(kmPerLitre = kmPerLitreFromGauge(since, config.value.tankLitres, level) ?: t.kmPerLitre)
        }
        save(drive.value.trip)
    }

    /** Shipped cameras plus the user's own, minus the ones the user removed. */
    fun loadCameras(shipped: List<String>) {
        val removed = prefs.getStringSet("camsRemoved", emptySet())!!
        val mine = prefs.getStringSet("camsMine", emptySet())!!.mapNotNull { Camera.parse(it, true) }
        cameras.value = shipped.mapNotNull { Camera.parse(it) }.filter { it.id !in removed } + mine
    }

    /** Notes the real limit of the road being driven, or with null goes back to the map. Without a known road it holds everywhere. */
    fun setLimit(kmh: Int?) {
        val d = drive.value
        val heading = d.bearing
        if (d.gps && d.lat != null && d.lon != null && heading != null) {
            val here = signHere(signs, d.lat, d.lon, heading.toDouble(), d.mapLimit)
            signs = (signs - setOfNotNull(here)) + listOfNotNull(kmh?.let { Sign(d.lat, d.lon, heading.toInt(), it, d.mapLimit) })
            prefs.edit().putStringSet("signs", signs.map { it.toCsv() }.toSet()).apply()
            drive.update { it.copy(roadLimit = kmh?.let { v -> Limit(v, mine = true) }) }
            edit { it.copy(limitKmh = null) }
        } else edit { it.copy(limitKmh = kmh) }
    }

    fun addCamera(camera: Camera) {
        cameras.update { it + camera }
        saveMine()
    }

    fun removeCamera(camera: Camera) {
        cameras.update { it - camera }
        if (camera.mine) saveMine()
        else prefs.edit().putStringSet("camsRemoved", prefs.getStringSet("camsRemoved", emptySet())!! + camera.id).apply()
    }

    private fun saveMine() =
        prefs.edit().putStringSet("camsMine", cameras.value.filter { it.mine }.map { it.toCsv() }.toSet()).apply()

    /** When the trip that [loadTrip] gives began and was last seen. */
    fun loadEnds() = TripEnds(prefs.getLong("tripStart", 0), prefs.getLong("tripEnd", 0), prefs.getInt("tripFrom", 0).takeIf { it > 0 }, prefs.getInt("tripTo", 0).takeIf { it > 0 })

    fun save(trip: Trip, ends: TripEnds = loadEnds()) {
        val segments = JSONArray()
        trip.segments.forEach { segments.put(if (it.stopped) -it.ms else it.ms) }
        val json = JSONObject()
            .put("distance", trip.distanceM).put("elapsed", trip.elapsedMs).put("stopped", trip.stoppedMs)
            .put("stops", trip.stops).put("max", trip.maxKmh)
            .put("accels", trip.hardAccels).put("brakes", trip.hardBrakes).put("segments", segments)
        val t = totals.value
        prefs.edit()
            .putString("trip", json.toString())
            .putLong("tripStart", ends.start).putLong("tripEnd", ends.end).putInt("tripFrom", ends.from ?: 0).putInt("tripTo", ends.to ?: 0)
            .putString("month", t.month)
            .putString("monthKm", t.monthKm.toString()).putString("odoKm", t.odoKm.toString())
            .putString("fillOdoKm", t.fillOdoKm?.toString()).putString("kmPerLitre", t.kmPerLitre?.toString())
            .apply()
    }

    /** The saved trip. Whether it goes on is for [isNewTrip] to say, once the satellites have told the time. */
    fun loadTrip(): Trip {
        // Written before the trip's own times were kept: told apart by the box's clock, as it was done then
        if (!prefs.contains("tripStart") && System.currentTimeMillis() - prefs.getLong("tripAt", 0) > NEW_TRIP_AFTER_MS) return Trip()
        return runCatching {
            val j = JSONObject(prefs.getString("trip", null)!!)
            val s = j.getJSONArray("segments")
            Trip(
                j.getDouble("distance"), j.getLong("elapsed"), j.getLong("stopped"), j.getInt("stops"),
                j.getDouble("max"), j.getInt("accels"), j.getInt("brakes"),
                List(s.length()) { i -> s.getLong(i).let { ms -> Segment(ms < 0, kotlin.math.abs(ms)) } },
            )
        }.getOrDefault(Trip())
    }

    private fun readConfig(): Config {
        val d = Config()
        return Config(
            prefs.getString("map", d.mapPkg)!!, prefs.getString("link", null),
            prefs.getInt("limit", 0).takeIf { it > 0 }, prefs.getInt("tank", d.tankLitres), prefs.getBoolean("camSound", d.cameraSound),
            ThemeMode.entries.find { it.name == prefs.getString("theme", "") } ?: d.theme,
            prefs.getBoolean("mapFirst", d.openMapAtStart), prefs.getBoolean("phoneOnHome", d.phoneOnHome), prefs.getBoolean("mapMoving", d.mapWhenMoving),
            Paint.entries.find { it.name == prefs.getString("accent", "") } ?: d.accent,
            Paint.entries.find { it.name == prefs.getString("glow", "") } ?: d.glow,
            Backdrop.entries.find { it.name == prefs.getString("backdrop", "") } ?: d.backdrop,
            SkyPick.entries.find { it.name == prefs.getString("sky", "") } ?: d.sky,
            prefs.getBoolean("traffic", d.traffic), RightSide.entries.find { it.name == prefs.getString("right", "") } ?: d.right,
            Plate(prefs.getString("plate", "")!!, prefs.getString("province", "")!!),
            prefs.getString("favourites", "")!!.split(",").filter { it.isNotEmpty() },
            prefs.getString("keys", "")!!.split(",").map {
                // The key for the car's data became the one for Android Auto; who picks the old one again keeps it
                if (it == "GAUGE") HomeKey.APPS.name else if (it == HomeKey.CAR.name && !prefs.getBoolean("keysLink", false)) HomeKey.LINK.name else it
            }.takeIf { it.size == d.keys.size } ?: d.keys,
            prefs.getBoolean("speedVoice", d.speedSound), prefs.getInt("phoneSize", d.phoneSize), prefs.getString("nav", null),
            prefs.getString("obd", null), readGauges(prefs.getString("gauges", "")!!),
            GaugeFace.entries.find { it.name == prefs.getString("dialFace", "") } ?: d.gaugeFace, prefs.getBoolean("report", d.report),
            Pet(prefs.getString("petName", d.pet.name)!!, PetKind.entries.find { it.name == prefs.getString("petKind", "") } ?: d.pet.kind, prefs.getInt("petAir", d.pet.airC), prefs.getBoolean("petTold", false), prefs.getInt("petAfter", d.pet.afterMin)),
        )
    }

    private fun readTotals(): Totals {
        fun num(key: String) = prefs.getString(key, null)?.toDoubleOrNull()
        return Totals(prefs.getString("month", "")!!, num("monthKm") ?: 0.0, num("odoKm") ?: 0.0, num("fillOdoKm"), num("kmPerLitre"))
    }
}
