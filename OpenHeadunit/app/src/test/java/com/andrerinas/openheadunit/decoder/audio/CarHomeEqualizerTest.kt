package com.andrerinas.openheadunit.decoder.audio

import app.carhome.Eq
import app.carhome.Sound
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class CarHomeEqualizerTest {
    @After fun reset() { Sound.eq.value = Eq() }

    private fun loudest(media: Boolean): Int {
        val mixer = AudioMixer()
        val state = mixer.registerChannel(4, 48000, 2, 1, media)
        val tone = ShortArray(960) { (10_000 * sin(2 * PI * (it / 2) / 48)).toInt().toShort() }
        var most = 0
        repeat(100) { cycle ->
            state.buffer.noteArrival(cycle * 10L, 480)
            state.buffer.write(tone, tone.size, cycle * 10L)
            val out = mixer.renderCycle(cycle * 10L, 480, arrayOf(state))
            if (cycle > 60) most = maxOf(most, out.maxOf { abs(it.toInt()) })
        }
        return most
    }

    @Test fun `music is shaped and spoken directions are not`() {
        Sound.eq.value = Eq(on = true, preamp = -12f)
        assertEquals(10_000 * 0.2512, loudest(media = true).toDouble(), 60.0)
        assertTrue(loudest(media = false) >= 9_990)
        Sound.eq.value = Eq(on = false, preamp = -12f)
        assertTrue("switched off", loudest(media = true) >= 9_990)
    }
}
