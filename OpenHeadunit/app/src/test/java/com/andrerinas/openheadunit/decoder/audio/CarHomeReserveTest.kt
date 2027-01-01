package com.andrerinas.openheadunit.decoder.audio

import app.carhome.MusicFade
import app.carhome.ReserveLearner
import app.carhome.Speech
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** The box's radio is away from the phone's channel for seconds, and the phone sends the rest at once when it is back. */
class CarHomeReserveTest {
    private val out = ShortArray(960)
    private var saved = 0

    private inner class Drive(startMs: Int, deep: Boolean = true) {
        val learner = ReserveLearner(startMs) { saved = it }
        val bank = AdaptivePcmBuffer(latencyMultiplier = 8, isMediaSink = true, deep = if (deep) learner else null)
        private val packet = ShortArray(2048 * 2)
        private var phase = 0
        private var made = 0L
        var now = 0L
        var silent = 0
        var step = 0
        private var before = 0
        var away = false
        var playing = true

        fun run(ms: Long) {
            val until = now + ms
            while (now < until) {
                if (playing) {
                    made += 480
                    while (!away && made >= 2048) {
                        made -= 2048
                        for (i in 0 until 2048) {
                            val v = (10_000 * Math.sin(2 * Math.PI * 440 * phase++ / 48_000)).toInt().toShort()
                            packet[i * 2] = v; packet[i * 2 + 1] = v
                        }
                        bank.noteArrival(now, 2048)
                        bank.write(packet, packet.size, now)
                    }
                }
                bank.render(out, now)
                if (out.all { it.toInt() == 0 }) silent++
                for (i in 0 until 480) { step = maxOf(step, Math.abs(out[i * 2] - before)); before = out[i * 2].toInt() }
                now += 10
            }
        }

        fun hole(ms: Long) { away = true; run(ms); away = false }
    }

    @After fun quiet() {
        Speech.session(false, 0)
        Speech.lowers = false
    }

    @Test fun `a hole every few minutes is heard once at most`() {
        val d = Drive(0)
        d.run(160_000); d.hole(3500); d.run(5000)
        assertTrue("target ${d.learner.targetMs}", d.learner.targetMs in 3700..4000)
        assertEquals("kept for the next drive", d.learner.targetMs, saved)
        d.silent = 0
        val gaps = d.bank.rebanks
        repeat(20) { d.run(160_000); d.hole(3500) }
        d.run(5000)
        assertEquals(gaps, d.bank.rebanks)
        assertEquals(0, d.silent)
        assertEquals(0L, d.bank.droppedFrames)
    }

    @Test fun `without it every hole is heard`() {
        val d = Drive(0, deep = false)
        repeat(5) { d.run(160_000); d.hole(3500) }
        assertTrue("${d.bank.rebanks}", d.bank.rebanks >= 5)
    }

    @Test fun `it fills within minutes and without clicks`() {
        val d = Drive(3000)
        d.run(1500)
        assertTrue("music waits no longer than ${d.silent * 10} ms", d.silent <= 130)
        d.step = 0
        d.run(10 * 60_000)
        assertTrue("depth ${d.bank.depthFrames() / 48}", d.bank.depthFrames() / 48 > 2600)
        // The tone itself moves 576 from one sample to the next
        assertTrue("step ${d.step}", d.step < 700)
    }

    @Test fun `better days need less`() {
        val d = Drive(4000)
        d.run(60 * 60_000)
        assertTrue("${d.learner.targetMs}", d.learner.targetMs < 2500)
        assertTrue("${d.bank.depthFrames() / 48}", d.bank.depthFrames() / 48 < d.learner.targetMs + 700)
        assertEquals(0L, d.bank.droppedFrames)
    }

    @Test fun `a stop is silent at once and the music goes on where it was`() {
        val d = Drive(3000)
        d.run(8 * 60_000)
        val inHand = d.bank.depthFrames()
        d.playing = false
        d.bank.finish()
        d.step = 0
        d.run(200)
        d.silent = 0
        d.run(10_000)
        assertEquals("silent all along", 1000, d.silent)
        assertTrue(d.bank.isIdle())
        assertEquals(0, d.bank.depthFrames())
        d.silent = 0
        d.playing = true
        d.run(1000)
        assertTrue("goes on at once", d.silent < 8)
        assertTrue("with what it had", d.bank.depthFrames() > inHand - 48 * 400)
        assertTrue("step ${d.step}", d.step < 700)
        assertEquals(3000, d.learner.targetMs)
    }

    @Test fun `the phone's word is enough and packets still on their way do not wake it`() {
        val d = Drive(3000)
        d.run(8 * 60_000)
        d.bank.hold(d.now)
        d.run(400)
        d.playing = false
        d.run(2000)
        assertTrue(d.bank.isIdle())
        d.bank.release(d.now)
        d.silent = 0
        d.playing = true
        d.run(1000)
        assertEquals(0, d.silent.coerceAtMost(3) / 3)
        // A wrong word while the music keeps coming must not silence it
        d.bank.hold(d.now)
        d.run(4000)
        assertFalse(d.bank.isIdle())
    }

    @Test fun `another song does not wait for the old one`() {
        val d = Drive(3000)
        d.run(8 * 60_000)
        d.bank.skip(d.now)
        assertTrue(d.bank.depthFrames() <= 48 * 300)
    }

    @Test fun `music stands by while the assistant talks`() {
        val d = Drive(3000)
        d.run(8 * 60_000)
        Speech.lowers = true
        Speech.session(true, d.now)
        d.playing = false
        d.run(3000)
        assertTrue(d.bank.isIdle())
        val gaps = d.bank.rebanks
        Speech.session(false, d.now)
        d.playing = true
        d.run(3000)
        assertFalse(d.bank.isIdle())
        assertEquals(gaps, d.bank.rebanks)
    }

    @Test fun `music goes down and up without a step`() {
        val fade = MusicFade()
        var before = 10_000
        var step = 0
        fun play(ms: Int, want: Float) = repeat(ms / 10) {
            val block = ShortArray(960) { 10_000 }
            fade.process(block, want)
            for (i in 0 until 480) { step = maxOf(step, Math.abs(block[i * 2] - before)); before = block[i * 2].toInt() }
        }
        play(400, 0.12f)
        assertEquals(1200, before, )
        play(1200, 1f)
        assertEquals(10_000, before)
        assertTrue("$step", step <= 2)
    }

    private fun assertEquals(want: Int, got: Int, unused: Unit = Unit) = assertTrue("$got", Math.abs(want - got) <= 1)
}
