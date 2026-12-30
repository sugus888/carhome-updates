package app.carhome

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The car's figures as they might be, for the gauges' X mode without an adapter: what the engine has to do is worked out from the
 * speed and its change, as GPS tells them, with the weight and gears of a small turbo car. Nothing here was measured, so
 * what someone would rely on, the fuel left, stays out. [movedMs] is how long the car has been driving already: it is warm then.
 */
class Pretend(movedMs: Long, outside: Float?, private val dice: Random = Random.Default) {
    private val air = outside ?: 32f
    private var speed = 0f
    private var push = 0f
    private var gear = 0
    private var sinceShift = 9f
    private var rpm = IDLE
    private var map = 33f
    private var pedal = 0f
    private var warm = 1 - exp(-movedMs / 60_000f / 4)
    private var oilWarm = 1 - exp(-movedMs / 60_000f / 9)
    private var bay = 10f
    private var fan = 0f
    private var trim = 0f
    private var clock = 0f

    /** Finds the gear for a car that has been going at [kmh] for a while, so that the hands do not start from standing. */
    fun settle(kmh: Float) = repeat(120) { step(kmh, 0f, 0.1f) }

    /** Moves on by [dt] seconds. GPS speaks once a second, so its [kmh] and [accel] in m/s² are run after, not jumped to. */
    fun step(kmh: Float, accel: Float, dt: Float): Map<Reading, Float> {
        fun near(from: Float, to: Float, s: Float) = from + (to - from) * (1 - exp(-dt / s))
        fun shake(by: Float) = (dice.nextFloat() * 2 - 1) * by
        clock += dt
        speed = max(0f, near(speed, kmh, 0.5f))
        push = near(push, if (kmh < 1) 0f else accel, 0.35f)
        val moving = speed > 1.5f
        val v = speed / 3.6f

        // Weight, wind and tyres; what is left of the engine after the gearbox
        val need = if (moving) v * (MASS * push + 0.39f * v * v + MASS * 9.81f * 0.012f) / 1000 / 0.87f else 0f
        val coasting = moving && need < 0.3f
        val kw = need.coerceIn(0f, MOST_KW) + 1.2f

        // Up as soon as the next gear can nearly do it, down only when this one clearly cannot, or it would hunt between two
        val want = max(1250f, kw * 9549 / min(80 + kw * 1.6f, 160f)).coerceAtMost(5400f)
        sinceShift += dt
        if (sinceShift > 0.7f) {
            val next = Gears.getOrNull(gear + 1)?.let { it * speed } ?: 0f
            val now = Gears[gear] * speed
            val to = if (next >= want * 0.88f) gear + 1 else if (gear > 0 && (now < want * 0.72f || now < 1050f)) gear - 1 else gear
            if (to != gear) {
                gear = to
                sinceShift = 0f
            }
        }
        val cold = 1 - warm
        val idle = IDLE + 450 * cold + 12 * sin(clock * 0.9f)
        // Pulling away the converter slips
        val slip = if (moving && !coasting) 1100 + min(kw * 45, 1500f) else idle
        rpm = near(rpm, (if (moving) max(Gears[gear] * speed, slip) else idle).coerceAtMost(6100f), if (sinceShift < 0.4f) 0.12f else 0.25f)

        // Torque asks for air; below about 1600 turns the turbo has nothing to push with, and it takes a moment to spin up
        val torque = kw * 9549 / max(rpm, 700f)
        val most = 105 + 115 * ((rpm - 1200) / 900).coerceIn(0f, 1f)
        val wanted = if (coasting) 23f else (18 + torque * 1.05f).coerceIn(25f, most)
        map = near(map, wanted, if (wanted > map && wanted > SEA) 0.55f else 0.18f)
        val load = if (coasting) 0f else ((map - 14) / 1.95f).coerceIn(0f, 100f)
        val gas = if (!moving || coasting) 0f else (kw / (MOST_KW * (0.35f + 0.65f * rpm / 5600)) * 100).coerceIn(4f, 100f)
        pedal = near(pedal, gas, 0.2f)

        // Heat follows over minutes; standing still it stays under the bonnet until the fan comes
        warm = near(warm, 1f, 240f)
        oilWarm = near(oilWarm, 1f, 540f)
        fan = near(fan, if (moving) load / 100 * 3 else 5f, 60f)
        bay = near(bay, if (speed > 40) 7f + max(0f, map - SEA) * 0.12f else 20f, 45f)
        trim = (trim + shake(0.5f) * dt * 4).coerceIn(-4f, 4f)

        val litres = if (coasting) 0f else 0.55f + 0.35f * cold + (kw - 1.2f) * 0.33f
        val rich = if (pedal > 80) 0.88f else 1f
        return mapOf(
            Reading.MAP to map + shake(0.6f),
            Reading.BOOST to (map - SEA) / 100 + shake(0.006f),
            Reading.RPM to rpm + shake(9f),
            Reading.SPEED to speed,
            Reading.THROTTLE to (11 + pedal * 0.72f + shake(0.3f)).coerceIn(0f, 100f),
            Reading.PEDAL to pedal,
            Reading.LOAD to (load + if (coasting) 0f else shake(0.8f)).coerceIn(0f, 100f),
            Reading.AIR to max(1.6f, litres * 3.04f) + shake(0.08f),
            Reading.BURN to litres,
            Reading.TIMING to (if (!moving) 7f else 33 - load * 0.24f + min(rpm / 1000, 4f)) + shake(0.6f),
            Reading.MIX to rich + shake(0.008f),
            Reading.TRIM_SHORT to if (coasting) 0f else trim,
            Reading.TRIM_LONG to 1.6f,
            Reading.VOLTS to 14.1f - 0.12f * warm + shake(0.04f),
            Reading.WATER to air + (88 - air) * warm + fan * warm,
            Reading.OIL to air + (92 - air) * oilWarm + fan * 1.5f * oilWarm,
            Reading.INTAKE to air + bay * (0.3f + 0.7f * warm),
            Reading.OUTSIDE to air,
        )
    }

    private companion object {
        const val IDLE = 780f
        const val MASS = 1300f
        const val MOST_KW = 88f
        const val SEA = 101f

        /** Turns a minute for each km/h, from the lowest gear to the highest: about 2000 at 100. */
        val Gears = floatArrayOf(128f, 80f, 55f, 41f, 32f, 25f, 20f)
    }
}
