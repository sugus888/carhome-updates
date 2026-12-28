package app.carhome

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class EqualizerTest {
    private fun tone(hz: Double, size: Double, block: Int) = ShortArray(960) { (size * sin(2 * PI * hz * (block * 480 + it / 2) / 48_000)).toInt().toShort() }

    /** Level after the equaliser has settled, in dB against the input, for left and right. */
    private fun level(hz: Double, eq: Eq, size: Double = 3000.0): Pair<Double, Double> {
        val e = Equalizer()
        val sum = DoubleArray(2)
        for (b in 0 until 200) {
            val x = tone(hz, size, b).also { e.process(it, eq) }
            if (b >= 100) x.forEachIndexed { i, v -> sum[i % 2] += v.toDouble() * v }
        }
        fun db(s: Double) = 20 * log10(sqrt(s / (100 * 480)).coerceAtLeast(1e-3) / (size / sqrt(2.0)))
        return db(sum[0]) to db(sum[1])
    }

    private fun one(hz: Int, db: Float) = Eq(on = true, bands = EqBands.map { if (it == hz) db else 0f })

    @Test fun offLeavesEverySampleAlone() {
        val e = Equalizer()
        val x = tone(1000.0, 32_767.0, 0)
        val same = x.copyOf()
        e.process(x, one(1000, 12f).copy(on = false, preamp = 6f, balance = 1f))
        assertArrayEquals(same, x)
    }

    @Test fun switchingOffEndsUntouched() {
        val e = Equalizer()
        val eq = one(100, 12f).copy(preamp = 6f, balance = -0.5f)
        for (b in 0 until 50) e.process(tone(100.0, 30_000.0, b), eq)
        for (b in 50 until 400) e.process(tone(100.0, 3000.0, b), eq.copy(on = false))
        val x = tone(100.0, 3000.0, 400)
        val same = x.copyOf()
        e.process(x, eq.copy(on = false))
        assertArrayEquals(same, x)
    }

    @Test fun aBandRaisesItsOwnToneOnly() {
        for (hz in EqBands) assertEquals("$hz Hz", 6.0, level(hz.toDouble(), one(hz, 6f)).first, 0.1)
        assertEquals("far away", 0.0, level(100.0, one(4000, 12f)).first, 0.1)
        assertEquals(-12.0, level(1000.0, one(1000, -12f)).second, 0.1)
    }

    @Test fun shelvesPreampAndBalance() {
        assertEquals(6.0, level(25.0, Eq(on = true, bass = 6f)).first, 0.5)
        assertEquals(6.0, level(18_000.0, Eq(on = true, treble = 6f)).first, 0.7)
        assertEquals(-5.0, level(1000.0, Eq(on = true, preamp = -5f)).first, 0.1)
        val (l, r) = level(1000.0, Eq(on = true, balance = 0.5f))
        assertEquals(-6.0, l, 0.1)
        assertEquals(0.0, r, 0.1)
    }

    @Test fun loudMusicNeverWrapsAround() {
        val e = Equalizer()
        val eq = Eq(on = true, bands = EqBands.map { 12f }, preamp = 12f, bass = 12f, treble = 12f)
        for (b in 0 until 100) {
            val x = tone(60.0, 32_767.0, b).also { e.process(it, eq) }
            assertTrue(x.all { abs(it.toInt()) <= 32_001 })
        }
    }

    @Test fun theCurveIsWhatIsHeard() {
        val eq = Eq(on = true).preset("x", EqPresets.first { it.first == "ร็อก" }.second)
        for (hz in listOf(50.0, 300.0, 1000.0, 5000.0)) assertEquals("$hz Hz", eq.curve(listOf(hz))[0].toDouble(), level(hz, eq).first, 0.15)
    }

    @Test fun settingsSurviveBeingWrittenDown() {
        val eq = Eq(on = true, bass = 2.5f, balance = -0.25f, bands = EqBands.indices.map { it - 7f })
        assertEquals(eq, Eq(on = true).with(eq.text()))
        assertEquals("damaged", Eq(), Eq().with("1,2,NaN"))
        assertTrue(EqPresets.all { it.second.size == EqBands.size })
    }
}
