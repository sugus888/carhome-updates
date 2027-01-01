package app.carhome

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class Goal(val title: String, val icon: Int) {
    HOME("บ้าน", R.drawable.car_ic_home), WORK("ที่ทำงาน", R.drawable.ic_briefcase)
}

data class Place(val lat: Double, val lon: Double) {
    fun toText() = "$lat,$lon"

    companion object {
        /** Anywhere the map knows. Also takes what Google Maps copies, with spaces and brackets. */
        fun parse(text: String): Place? {
            val p = text.trim().trim('(', ')').split(',', ' ').filter { it.isNotBlank() }.map { it.toDoubleOrNull() ?: return null }
            return if (p.size == 2 && p[0] in 5.5..20.6 && p[1] in 97.2..105.8) Place(p[0], p[1]) else null
        }
    }
}

enum class Guiding { SEARCHING, ON_WAY, NO_WAY, ARRIVED }

/** The drive to one of the user's two places. [at] is how many metres of [route] are behind the car. */
data class Guidance(val goal: Goal, val state: Guiding, val route: Route? = null, val at: Double = 0.0) {
    val leftM get() = ((route?.long ?: 0.0) - at).roundToInt().coerceAtLeast(0)
    val leftS get() = route?.let { (it.lasts - it.secondsAt(at)).toLong().coerceAtLeast(0) } ?: 0
    val share get() = route?.let { (at / it.long.coerceAtLeast(1.0)).coerceIn(0.0, 1.0).toFloat() } ?: 0f

    /** The next thing to do, as soon as it is worth showing. */
    val turn: Turn?
        get() {
            if (state != Guiding.ON_WAY || route == null) return null
            val next = route.turns.firstOrNull { it.at > at - 8 } ?: return Turn(leftM, goal.title, "ถึงแล้ว", 0, leftM, leftS)
            return Turn((next.at - at).roundToInt().coerceAtLeast(0), next.road.ifEmpty { next.action }, next.action, next.bend, leftM, leftS)
        }
}

/** Keeps the car on its route: how far along it is, or that it has left it. */
class Follower(private val route: Route) {
    var at = 0.0
        private set
    private var off = 0

    /** False once the car is surely somewhere else, and a new way is needed. */
    fun onFix(lat: Double, lon: Double, heading: Double?, accuracyM: Float): Boolean {
        val squeeze = cos(Math.toRadians(lat))
        val px = lon * 1e5
        val py = lat * 1e5
        var best = Double.MAX_VALUE
        var bestAt = at
        var i = route.metres.binarySearch(at - 60).let { if (it >= 0) it else -it - 1 }.coerceAtLeast(1)
        // No car gets further between two fixes, even after a tunnel
        while (i < route.metres.size && route.metres[i - 1] < at + 3000) {
            val ax = (route.x[i - 1] - px) * squeeze * 1.11195
            val ay = (route.y[i - 1] - py) * 1.11195
            val vx = (route.x[i] - route.x[i - 1]) * squeeze * 1.11195
            val vy = (route.y[i] - route.y[i - 1]) * 1.11195
            val l2 = vx * vx + vy * vy
            if (l2 > 0) {
                val t = (-(ax * vx + ay * vy) / l2).coerceIn(0.0, 1.0)
                var d = hypot(ax + t * vx, ay + t * vy)
                val there = route.metres[i - 1] + t * (route.metres[i] - route.metres[i - 1])
                // The other side of the same road is no better, nor a later pass over the same spot
                if (heading != null && abs((Math.toDegrees(atan2(vx, vy)) - heading + 540).mod(360.0) - 180) > 100) d += 40
                d += abs(there - at) * 0.01
                if (d < best) { best = d; bestAt = there }
            }
            i++
        }
        if (best < maxOf(35f, accuracyM * 1.5f)) {
            at = bestAt
            off = 0
        } else off++
        return off < 4
    }
}

/** Shows the way home and to work without a phone and without internet. Nothing of it leaves the box. */
object Guide {
    val places = MutableStateFlow(emptyMap<Goal, Place>())
    val now = MutableStateFlow<Guidance?>(null)

    /** How far each place is from here, while nobody is being led: seconds and metres. */
    val previews = MutableStateFlow(emptyMap<Goal, Pair<Long, Int>>())

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "routes").apply { priority = Thread.MIN_PRIORITY + 1; isDaemon = true } }
    private val asked = AtomicInteger()
    private var router: Router? = null
    private var follower: Follower? = null
    private var searchedAt = 0L
    private var looked: Triple<Double, Double, Long>? = null
    private val prefs get() = app.getSharedPreferences("places", Context.MODE_PRIVATE)

    fun init(c: Context) {
        app = c.applicationContext
        places.value = Goal.entries.mapNotNull { g -> prefs.getString(g.name, null)?.let(Place::parse)?.let { g to it } }.toMap()
        // The box went off on the way, for fuel or a coffee: on with it
        val goal = Goal.entries.find { it.name == prefs.getString("to", null) }
        if (goal in places.value && System.currentTimeMillis() - prefs.getLong("since", 0) in 0..RESUME_MS) now.value = Guidance(goal!!, Guiding.SEARCHING)
    }

    fun set(goal: Goal, place: Place?) {
        prefs.edit().apply { if (place == null) remove(goal.name) else putString(goal.name, place.toText()) }.apply()
        places.update { if (place == null) it - goal else it + (goal to place) }
        previews.update { it - goal }
        looked = null
        if (now.value?.goal == goal) { if (place == null) stop() else start(goal) }
    }

    fun start(goal: Goal) {
        if (goal !in places.value) return
        follower = null
        now.value = Guidance(goal, Guiding.SEARCHING)
        keep()
        search(Car.drive.value)
    }

    fun stop() {
        asked.incrementAndGet()
        follower = null
        now.value = null
        looked = null
        prefs.edit().remove("to").apply()
    }

    private var keptAt = 0L

    private fun keep() {
        keptAt = System.currentTimeMillis()
        prefs.edit().putString("to", now.value?.goal?.name).putLong("since", keptAt).apply()
    }

    private fun finder(): Router? = router ?: GraphFile.open(app)?.let { Router(it) }?.also { router = it }

    private fun search(d: Drive) {
        val goal = now.value?.goal ?: return
        val to = places.value[goal] ?: return stop()
        val lat = d.lat ?: return
        val lon = d.lon ?: return
        val id = asked.incrementAndGet()
        searchedAt = System.currentTimeMillis()
        val heading = d.bearing?.toDouble()?.takeIf { d.speedKmh >= 8 }
        thread.execute {
            val began = System.nanoTime()
            val route = runCatching { finder()?.find(lat, lon, heading, to.lat, to.lon) { id != asked.get() } }.onFailure { Log.e("CarHome", "route", it) }.getOrNull()
            // Never where from or where to: others can read the log
            Log.i("CarHome", "route: ${if (route == null) "none" else "found"} in ${(System.nanoTime() - began) / 1_000_000} ms, ${router?.looked} roads looked at")
            // Kept for a new search nearby, unless it was a long way
            router?.run { if (kept > 800) forget() }
            main.post {
                if (id != asked.get()) return@post
                follower = route?.let(::Follower)
                now.value = Guidance(goal, if (route == null) Guiding.NO_WAY else Guiding.ON_WAY, route)
            }
        }
    }

    /** Every position of the car, on the main thread. */
    fun onFix(d: Drive) {
        val g = now.value ?: return preview(d)
        val lat = d.lat ?: return
        val lon = d.lon ?: return
        val age = System.currentTimeMillis() - searchedAt
        if (System.currentTimeMillis() - keptAt > 60_000 && g.state != Guiding.ARRIVED) keep()
        when (g.state) {
            Guiding.SEARCHING -> if (searchedAt == 0L || age > 60_000) search(d)
            Guiding.NO_WAY -> if (age > 30_000) search(d)
            Guiding.ARRIVED -> if (age > ARRIVED_MS || places.value[g.goal]?.let { metres(lat, lon, it.lat, it.lon) > 300 } == true) stop()
            Guiding.ON_WAY -> {
                val f = follower ?: return search(d)
                if (!f.onFix(lat, lon, d.bearing?.toDouble()?.takeIf { d.speedKmh >= 8 }, d.accuracyM ?: 10f)) {
                    // The old line stays in sight until the new one is there, but what its sign says is no longer true
                    now.value = g.copy(state = Guiding.SEARCHING)
                    return search(d)
                }
                val next = g.copy(at = f.at)
                if (next.leftM < ARRIVED_M) {
                    searchedAt = System.currentTimeMillis()
                    prefs.edit().remove("to").apply()
                    now.value = next.copy(state = Guiding.ARRIVED)
                } else now.value = next
            }
        }
    }

    /** Now and then, as the figures only change by driving. */
    private fun preview(d: Drive) {
        val lat = d.lat ?: return
        val lon = d.lon ?: return
        if (places.value.isEmpty()) return
        val t = System.currentTimeMillis()
        looked?.let { (y, x, at) -> if (metres(lat, lon, y, x) < 2000 || t - at < 120_000) return }
        looked = Triple(lat, lon, t)
        val id = asked.incrementAndGet()
        val to = places.value
        thread.execute {
            val found = to.mapNotNull { (goal, p) ->
                runCatching { finder()?.find(lat, lon, null, p.lat, p.lon) { id != asked.get() } }.getOrNull()?.let { goal to (it.lasts.toLong() to it.long.roundToInt()) }
            }.toMap()
            router?.forget()
            main.post { if (id == asked.get()) previews.value = found }
        }
    }

    private const val RESUME_MS = 45 * 60_000L
    private const val ARRIVED_MS = 60_000L
    private const val ARRIVED_M = 35
}

fun timeText(s: Long): String {
    val m = ((s + 30) / 60).coerceAtLeast(1)
    return if (m < 60) "$m นาที" else "${m / 60} ชม. ${m % 60} น."
}
