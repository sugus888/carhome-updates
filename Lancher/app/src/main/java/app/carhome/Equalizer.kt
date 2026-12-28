package app.carhome

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Middle of each band in Hz, two thirds of an octave apart. */
val EqBands = listOf(25, 40, 63, 100, 160, 250, 400, 630, 1000, 1600, 2500, 4000, 6300, 10_000, 16_000)
const val EQ_RANGE = 12f
private const val RATE = 48_000.0

/** How the music is shaped, in dB. [balance] runs from -1, only left, to 1, only right. */
data class Eq(
    val on: Boolean = false,
    val name: String = "แบน",
    val bands: List<Float> = EqBands.map { 0f },
    val preamp: Float = 0f,
    val bass: Float = 0f,
    val treble: Float = 0f,
    val balance: Float = 0f,
) {
    fun text() = (listOf(preamp, bass, treble, balance) + bands).joinToString(",")

    /** These sliders with the values that [text] wrote; damaged text changes nothing. */
    fun with(text: String?): Eq {
        val v = text?.split(',')?.map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return this } ?: return this
        if (v.size != 4 + EqBands.size) return this
        fun db(x: Float) = x.coerceIn(-EQ_RANGE, EQ_RANGE)
        return copy(preamp = db(v[0]), bass = db(v[1]), treble = db(v[2]), balance = v[3].coerceIn(-1f, 1f), bands = v.drop(4).map(::db))
    }
}

private fun preset(name: String, vararg db: Number): Pair<String, List<Float>> = name to db.map { it.toFloat() }

val EqPresets = listOf(
    preset("แบน", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    preset("เบสแน่น", 5, 6, 6, 5, 3, 1, 0, 0, 0, 0, 0, 0.5, 1, 1, 1),
    preset("เสียงร้องชัด", -3, -3, -2, -1, -1, 0, 1, 2, 3, 3.5, 3.5, 2.5, 1, 0, 0),
    preset("ร็อก", 4, 4, 4, 3, 1, -1, -2, -1.5, 0, 1, 2.5, 3.5, 4, 4, 4),
    preset("ป๊อป", 1, 2, 3, 3, 2, 0, -1, -0.5, 1, 2, 2.5, 2.5, 2, 2, 2),
    preset("ลูกทุ่ง", 2, 3, 3.5, 3, 1, 0, 0.5, 1.5, 2.5, 3, 2.5, 2, 2, 1.5, 1),
    preset("แดนซ์", 6, 6.5, 6, 4, 1, -1, -2, -1, 0, 1, 2, 3, 3.5, 4, 4),
    preset("อะคูสติก", 2, 2, 2, 1.5, 1, 1, 0.5, 0.5, 1, 1.5, 2, 2.5, 2.5, 2, 1.5),
    // Road noise covers the lows and the consonants
    preset("ทางด่วน", 3, 4, 5, 5, 4, 2, 0, 0, 1, 2, 3, 3, 2, 1, 0),
)

/** The user's own places to keep a sound. */
val EqOwn = listOf("ของฉัน 1", "ของฉัน 2", "ของฉัน 3")

/** A preset leaves some room for what it raises, so that the limiter seldom has to work. */
fun Eq.preset(name: String, bands: List<Float>): Eq {
    val room = bands.max().coerceAtLeast(0f) * 0.6f
    return copy(name = name, bands = bands, preamp = -(room * 2).roundToInt() / 2f, bass = 0f, treble = 0f)
}

/** The sound settings: read by the mixer a hundred times a second, written by the page. */
object Sound {
    const val EDITED = "ปรับเอง"
    val eq = MutableStateFlow(Eq())
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences("sound", Context.MODE_PRIVATE)
        prefs = p
        eq.value = Eq(p.getBoolean("on", false), p.getString("name", null) ?: Eq().name).with(p.getString("now", null))
    }

    fun edit(change: (Eq) -> Eq) {
        eq.update(change)
        save()
    }

    /** Moves a slider. An own sound keeps its name and is saved along; a ready-made one becomes an edited one. */
    fun turn(change: (Eq) -> Eq) = edit { old -> change(old).let { if (it.name in EqOwn) it else it.copy(name = EDITED) } }

    fun pick(name: String) = edit { now ->
        EqPresets.find { it.first == name }?.let { now.preset(name, it.second) } ?: now.copy(name = name).with(prefs?.getString(name, null) ?: now.text())
    }

    fun keep(name: String) = edit { it.copy(name = name) }

    private fun save() {
        val now = eq.value
        prefs?.edit()?.putBoolean("on", now.on)?.putString("name", now.name)?.putString("now", now.text())
            ?.apply { if (now.name in EqOwn) putString(now.name, now.text()) }?.apply()
    }
}

/** One second-order filter of the well-known audio cookbook by R. Bristow-Johnson, for two channels. */
class Biquad(private val kind: Kind, private val hz: Double, private val q: Double) {
    enum class Kind { PEAK, LOW, HIGH }

    var db = 0f
        private set
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private val s = DoubleArray(4)

    fun set(value: Float) {
        if (value == db) return
        db = value
        val a = 10.0.pow(value / 40.0)
        val w = 2 * PI * hz / RATE
        val c = cos(w)
        val alpha = sin(w) / (2 * q)
        val r = 2 * sqrt(a) * alpha
        val a0: Double
        when (kind) {
            Kind.PEAK -> {
                a0 = 1 + alpha / a
                b0 = 1 + alpha * a; b1 = -2 * c; b2 = 1 - alpha * a
                a1 = -2 * c; a2 = 1 - alpha / a
            }
            Kind.LOW -> {
                a0 = (a + 1) + (a - 1) * c + r
                b0 = a * ((a + 1) - (a - 1) * c + r); b1 = 2 * a * ((a - 1) - (a + 1) * c); b2 = a * ((a + 1) - (a - 1) * c - r)
                a1 = -2 * ((a - 1) + (a + 1) * c); a2 = (a + 1) + (a - 1) * c - r
            }
            Kind.HIGH -> {
                a0 = (a + 1) - (a - 1) * c + r
                b0 = a * ((a + 1) + (a - 1) * c + r); b1 = -2 * a * ((a - 1) + (a + 1) * c); b2 = a * ((a + 1) + (a - 1) * c - r)
                a1 = 2 * ((a - 1) - (a + 1) * c); a2 = (a + 1) - (a - 1) * c - r
            }
        }
        b0 /= a0; b1 /= a0; b2 /= a0; a1 /= a0; a2 /= a0
    }

    /** Runs over one channel of the interleaved [x]. */
    fun run(x: DoubleArray, count: Int, channel: Int) {
        var z1 = s[channel * 2]
        var z2 = s[channel * 2 + 1]
        var i = channel
        while (i < count) {
            val v = x[i]
            val y = b0 * v + z1
            z1 = b1 * v - a1 * y + z2
            z2 = b2 * v - a2 * y
            x[i] = y
            i += 2
        }
        s[channel * 2] = z1
        s[channel * 2 + 1] = z2
    }

    fun clear() = s.fill(0.0)

    /** How much it raises [f] Hz, in dB. */
    fun response(f: Double): Double {
        val w = 2 * PI * f / RATE
        fun power(p: Double, q: Double, r: Double): Double {
            val re = p + q * cos(w) + r * cos(2 * w)
            val im = q * sin(w) + r * sin(2 * w)
            return re * re + im * im
        }
        return 10 * log10(power(b0, b1, b2) / power(1.0, a1, a2))
    }
}

private const val BASS = 15
private const val TREBLE = 16

private fun filters() = EqBands.map { Biquad(Biquad.Kind.PEAK, it.toDouble(), 2.145) } +
    Biquad(Biquad.Kind.LOW, 90.0, 0.707) + Biquad(Biquad.Kind.HIGH, 8000.0, 0.707)

private fun Eq.gain(i: Int) = when (i) {
    BASS -> bass
    TREBLE -> treble
    else -> bands[i]
}

/** The whole curve at each of [hz], in dB, for drawing. */
fun Eq.curve(hz: List<Double>): List<Float> {
    val all = filters().mapIndexedNotNull { i, f -> f.takeIf { gain(i) != 0f }?.also { it.set(gain(i)) } }
    return hz.map { f -> (preamp + all.sumOf { it.response(f) }).toFloat() }
}

/**
 * Shapes blocks of 48 kHz stereo music in place. Every change glides, so neither a slider nor the switch clicks,
 * and once everything stands at zero the samples are left alone. Belongs to one mixer channel and its thread.
 */
class Equalizer {
    private val filters = filters()
    private var pre = 0f
    private var balance = 0f
    private var left = 1.0
    private var right = 1.0
    private var peak = 0.0
    private var idle = true
    private var x = DoubleArray(0)

    fun process(block: ShortArray, want: Eq) {
        var rest = true
        fun glide(from: Float, to: Float, step: Float) = if (abs(to - from) <= step) to else if (to > from) from + step else from - step
        filters.forEachIndexed { i, f ->
            f.set(glide(f.db, if (want.on) want.gain(i) else 0f, 0.75f))
            if (f.db != 0f) rest = false
        }
        pre = glide(pre, if (want.on) want.preamp else 0f, 0.75f)
        balance = glide(balance, if (want.on) want.balance else 0f, 0.05f)
        if (pre != 0f || balance != 0f || left != 1.0 || right != 1.0 || peak > CEILING) rest = false
        if (rest) {
            if (!idle) filters.forEach { it.clear() }
            idle = true
            peak = 0.0
            return
        }
        idle = false
        val n = block.size
        if (x.size < n) x = DoubleArray(n)
        val gain = 10.0.pow(pre / 20.0)
        val toLeft = gain * (1 - balance.coerceAtLeast(0f))
        val toRight = gain * (1 + balance.coerceAtMost(0f))
        val stepLeft = (toLeft - left) / (n / 2)
        val stepRight = (toRight - right) / (n / 2)
        for (i in 0 until n / 2) {
            left += stepLeft
            right += stepRight
            x[2 * i] = block[2 * i] * left
            x[2 * i + 1] = block[2 * i + 1] * right
        }
        left = toLeft
        right = toRight
        for (f in filters) if (f.db != 0f) {
            f.run(x, n, 0)
            f.run(x, n, 1)
        } else f.clear()
        // The limiter: turns down at once for a peak and comes back slowly, both sides alike
        for (i in 0 until n step 2) {
            peak = maxOf(peak * RELEASE, abs(x[i]), abs(x[i + 1]))
            val hold = if (peak > CEILING) CEILING / peak else 1.0
            block[i] = (x[i] * hold).roundToInt().toShort()
            block[i + 1] = (x[i + 1] * hold).roundToInt().toShort()
        }
    }

    private companion object {
        const val CEILING = 32_000.0
        /** Falls by 60 dB in about a second. */
        const val RELEASE = 0.99985
    }
}
