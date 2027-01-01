package app.carhome

import org.junit.Assert.*
import org.junit.Test

class WaysTest {
    private val watch = WayWatch()

    private fun step(s: Int, looking: Boolean = true, up: Boolean = false, unreadable: Boolean = false, joining: Boolean = false, connected: Boolean = false, allowed: Boolean = true) =
        watch.step(s * 1000L, looking, up, unreadable, joining, connected, allowed)

    @Test fun `a hotspot that never comes up is given up with its reason`() {
        assertNull(step(0))
        assertNull(step(74))
        assertEquals(WayTrouble.NOT_UP, step(75))
        assertEquals(WayTrouble.NOT_ALLOWED, step(76, allowed = false))
    }

    @Test fun `a car that is off does not count`() {
        step(0)
        step(60, looking = false)
        assertNull(step(100))
        assertEquals(WayTrouble.NOT_UP, step(175))
    }

    @Test fun `waiting for a phone that is not there is no trouble`() {
        for (s in 0..3600) assertNull(step(s, up = true))
    }

    @Test fun `a phone that stays out the first time sends us back`() {
        assertNull(step(0, up = true, joining = true))
        assertNull(step(50, up = true)) // it gives up and begins anew
        assertNull(step(89, up = true, joining = true))
        assertEquals(WayTrouble.REFUSED, step(90, up = true, joining = true))
    }

    @Test fun `once it has worked a phone that stays out changes nothing`() {
        step(0, up = true, connected = true)
        for (s in 1..600) assertNull(step(s, up = true, joining = true))
    }

    @Test fun `a hotspot without a name ends at once`() = assertEquals(WayTrouble.UNREADABLE, step(0, up = true, unreadable = true))

    private val counter = CutCounter()
    private var now = 0L
    private var runs = 0L

    private fun play(ms: Int, sounds: Boolean = true) = repeat(ms / 10) { counter.block(now, sounds, runs); now += 10 }

    @Test fun `silences nobody asked for are counted`() {
        play(60_000)
        runs++
        play(3000, sounds = false)
        play(1000)
        runs++
        play(1500, sounds = false)
        play(1000)
        val f = counter.take()
        assertEquals(2, f.cuts)
        assertEquals(3000, f.longestMs)
        assertEquals(4500, f.silentMs)
        assertEquals(62_000, f.heardMs)
        assertEquals(Fared(), counter.take())
    }

    @Test fun `a pause and another song are not`() {
        play(1000)
        runs++
        play(500, sounds = false)
        counter.meant()
        play(5000, sounds = false)
        play(1000)
        play(8000, sounds = false) // stopped with music in hand: it never ran out
        play(1000)
        runs++
        play(60_000, sounds = false) // the phone said nothing of its pause
        play(1000)
        assertEquals(0, counter.take().cuts)
    }

    @Test fun `a new sink starts its own count`() {
        runs = 5
        play(100)
        counter.fresh()
        runs = 0
        play(100)
        runs = 1
        play(200, sounds = false)
        play(100)
        assertEquals(1, counter.take().cuts)
    }
}
