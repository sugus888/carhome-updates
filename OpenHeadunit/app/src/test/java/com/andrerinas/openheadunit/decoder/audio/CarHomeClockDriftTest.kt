package com.andrerinas.openheadunit.decoder.audio

import org.junit.Assert.*
import org.junit.Test

/** The phone's audio clock runs [ppm] slower than the box's, for hours. */
class CarHomeClockDriftTest {
    private val out = ShortArray(960)

    private fun drive(isMedia: Boolean, hours: Double, ppm: Int): Pair<AdaptivePcmBuffer, Int> {
        val bank = AdaptivePcmBuffer(latencyMultiplier = 8, isMediaSink = isMedia)
        val packet = ShortArray(2048 * 2)
        var phase = 0
        var arrived = 0L
        fun feed(now: Long) {
            for (i in 0 until 2048) {
                val v = (10_000 * Math.sin(2 * Math.PI * 440 * phase++ / 48_000)).toInt().toShort()
                packet[i * 2] = v; packet[i * 2 + 1] = v
            }
            bank.noteArrival(now, 2048)
            bank.write(packet, packet.size, now)
            arrived += 2048
        }
        var largestStep = 0
        var before = 0
        repeat((hours * 360_000).toInt()) { cycle ->
            val now = cycle * 10L
            // The first half second comes at once, as Android Auto sends it
            while (arrived < 24_000 + now * 48 * (1_000_000 - ppm) / 1_000_000) feed(now)
            bank.render(out, now)
            if (cycle > 100) for (i in 0 until 480) { largestStep = maxOf(largestStep, Math.abs(out[i * 2] - before)); before = out[i * 2].toInt() }
            else before = out[958].toInt()
        }
        return bank to largestStep
    }

    @Test fun `music keeps its reserve when the box clock is faster`() {
        val (bank, step) = drive(isMedia = true, hours = 3.0, ppm = 100)
        assertEquals("no gaps", 0L, bank.rebanks)
        assertTrue("reserve ${bank.depthFrames()} of ${bank.targetFrames()}", bank.depthFrames() > bank.targetFrames() / 2)
        assertTrue("it was needed", bank.stretchedFrames > 0)
        // A 440 Hz tone this loud moves 576 from one sample to the next
        assertTrue("no clicks, largest step $step", step < 700)
    }

    @Test fun `without the repair the reserve runs dry`() {
        val (bank, _) = drive(isMedia = false, hours = 3.0, ppm = 100)
        assertTrue("gaps ${bank.rebanks}", bank.rebanks > 0)
        assertEquals(0L, bank.stretchedFrames)
    }

    @Test fun `equal clocks are left alone`() = assertEquals(0L, drive(isMedia = true, hours = 0.2, ppm = 0).first.stretchedFrames)
}
