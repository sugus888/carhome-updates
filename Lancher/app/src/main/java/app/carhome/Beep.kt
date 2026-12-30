package app.carhome

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlin.math.PI
import kotlin.math.sin

/** The warnings, told apart by how many beeps and how high. */
enum class Beep(val times: Int, val hertz: Double) {
    /** A camera has come into view, or is a kilometre away. */
    AHEAD(2, 1050.0),

    /** A camera is close. */
    CLOSE(3, 1050.0),
    TOO_FAST(3, 1400.0),
    LOWER_LIMIT(1, 1050.0),
    PASSED(1, 700.0);

    /**
     * Sounds on top of the music. It neither asks for the audio focus nor calls itself a warning or a voice: for any of
     * those Android, or the box, turns the music down or stops it. Well below full volume, so that the two together stay clean.
     */
    fun play() {
        runCatching {
            val sound = beeps(times, hertz)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(BEEP_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(sound.size * 2).build()
            track.write(sound, 0, sound.size)
            track.play()
            Handler(Looper.getMainLooper()).postDelayed({ track.release() }, sound.size * 1000L / BEEP_RATE + 500)
        }.onFailure { Log.w("CarHome", "beep", it) }
    }
}

const val BEEP_RATE = 48_000
private const val LOUD = 0.4
private const val ON_MS = 90
private const val OFF_MS = 80
private const val EDGE_MS = 8

/** Short tones with silence between; each swells and fades within a few milliseconds, as a hard edge is heard as a click. */
fun beeps(times: Int, hertz: Double): ShortArray {
    val on = BEEP_RATE * ON_MS / 1000
    val step = on + BEEP_RATE * OFF_MS / 1000
    val edge = BEEP_RATE * EDGE_MS / 1000.0
    return ShortArray(step * times) { i ->
        val at = i % step
        if (at >= on) 0 else {
            val swell = minOf(at / edge, (on - 1 - at) / edge, 1.0)
            (sin(2 * PI * hertz * at / BEEP_RATE) * swell * LOUD * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
