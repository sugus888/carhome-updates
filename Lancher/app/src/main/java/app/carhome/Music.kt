package app.carhome

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

/** The music held in hand by the Android Auto receiver, as far as the rest of the app may act on it. */
interface MusicBank {
    /** Silence now, and keep what is in hand for when the music goes on. */
    fun hold(nowMs: Long)

    fun release(nowMs: Long)

    /** Another song is on its way: what is in hand is no longer wanted. */
    fun skip(nowMs: Long)
}

/**
 * How much music to keep in hand, learned from how long the phone's data stays away. The box's one radio leaves the phone's
 * channel to look for other networks, every few minutes and for seconds. What tells such a hole from a pause is the
 * burst after it: the phone sends at once what it could not send before.
 */
class ReserveLearner(startMs: Int = 0, private val save: (Int) -> Unit = {}) {
    var targetMs = startMs.coerceIn(0, MOST_MS)
        private set
    private var last = -1L
    private var gap = 0L
    private var gapEnd = 0L
    private var got = 0L
    private var windowFrom = -1L
    private var windowNeed = 0

    fun onArrival(nowMs: Long, frames: Int) {
        val away = if (last < 0) 0 else nowMs - last
        last = nowMs
        if (away in 300..6000) {
            gap = away
            gapEnd = nowMs
            got = 0
        } else if (away > 6000) gap = 0
        if (gap > 0) {
            got += frames
            val since = nowMs - gapEnd
            if (since > 500) gap = 0
            else if (got * 1000 / 48_000 - since >= minOf(gap / 2, 700)) {
                need((gap + SPARE_MS).toInt().coerceIn(LEAST_MS, MOST_MS))
                gap = 0
            }
        }
        if (windowFrom < 0) windowFrom = nowMs
        if (nowMs - windowFrom < WINDOW_MS) return
        // Better days: less in hand means a shorter wait at the start and after a change of song
        val less = maxOf(targetMs * 4 / 5, windowNeed).let { if (it < LEAST_MS) 0 else it }
        windowFrom = nowMs
        windowNeed = 0
        if (less != targetMs) {
            targetMs = less
            save(less)
        }
    }

    /** The phone stopped the music on purpose: the silence that follows says nothing about the link. */
    fun stopped() {
        last = -1
        gap = 0
    }

    private fun need(ms: Int) {
        windowNeed = maxOf(windowNeed, ms)
        if (ms <= targetMs) return
        targetMs = ms
        save(ms)
    }

    companion object {
        const val LEAST_MS = 400
        const val MOST_MS = 5000
        private const val SPARE_MS = 300
        private const val WINDOW_MS = 15 * 60_000L
    }
}

/** Keeps the music going while the phone's data stays away. */
object MusicReserve {
    val on = MutableStateFlow(false)

    /** The one music sink that plays; the receiver puts it here. */
    @Volatile var bank: MusicBank? = null
    private var prefs: SharedPreferences? = null
    private var title: String? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences("sound", Context.MODE_PRIVATE)
        prefs = p
        on.value = p.getBoolean("reserve", true)
        Speech.volume.value = p.getInt("speech", 70)
        Speech.lowers = true
    }

    fun turn(now: Boolean) {
        on.value = now
        prefs?.edit()?.putBoolean("reserve", now)?.apply()
    }

    fun speech(percent: Int) {
        Speech.volume.value = percent
        prefs?.edit()?.putInt("speech", percent)?.apply()
    }

    /** Starts with what the last drive needed, and on a new box with what the box of this car was seen to need most of the time. */
    fun learner() = ReserveLearner(prefs?.getInt("reserveMs", 2000) ?: 2000) {
        prefs?.edit()?.putInt("reserveMs", it)?.apply()
        Diary.add("music reserve now $it ms")
    }

    /** What the phone says about its player. Only a change counts: it repeats itself every second. */
    fun playing(was: Boolean?, now: Boolean, nowMs: Long) {
        if (!now) Ways.counter.meant()
        if (was == now || was == null) return
        if (now) bank?.release(nowMs) else bank?.hold(nowMs)
    }

    /** When the song last became another one. */
    @Volatile var changedAt = Long.MIN_VALUE / 2
        private set

    fun song(now: String, nowMs: Long) {
        if (now == title) return
        if (title != null) changedAt = nowMs
        Ways.counter.meant()
        title = now
    }
}

/** Who else speaks. The phone sends music and voices apart and leaves it to the car to make them fit. */
object Speech {
    /** Loudness of the assistant, directions and messages next to the music, in percent. */
    val volume = MutableStateFlow(100)

    /** Whether speech takes the music down at all: from the start of the app on, so that the mixer by itself changes nothing. */
    @Volatile var lowers = false
    @Volatile private var sessionUntil = 0L
    @Volatile private var heardAt = Long.MIN_VALUE / 2

    fun session(on: Boolean, nowMs: Long) {
        // It ends by itself too, should the phone never say so
        sessionUntil = if (on) nowMs + 60_000 else 0
    }

    fun heard(nowMs: Long) {
        heardAt = nowMs
    }

    fun assistant(nowMs: Long) = nowMs < sessionUntil

    /** How much of the music is left now. */
    fun music(nowMs: Long) = if (!lowers) 1f else if (assistant(nowMs)) 0.12f else if (nowMs - heardAt < 600) 0.45f else 1f
}

/** Takes the music down in a third of a second and lets it come back in one, without a step anywhere. */
class MusicFade {
    private var gain = 1f

    fun process(block: ShortArray, want: Float) {
        if (gain == 1f && want == 1f) return
        for (i in block.indices step 2) {
            gain = if (want < gain) maxOf(want, gain - 1f / 14_400) else minOf(want, gain + 1f / 43_200)
            block[i] = (block[i] * gain).toInt().toShort()
            block[i + 1] = (block[i + 1] * gain).toInt().toShort()
        }
    }
}
