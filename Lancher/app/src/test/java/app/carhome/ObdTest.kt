package app.carhome

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ObdTest {
    @Test fun readsWhatAdaptersAnswer() {
        assertEquals(1726f, decode(Reading.RPM, "410C1AF8\r\r")!!, 0f)
        assertEquals("with spaces", 83f, decode(Reading.WATER, "41 05 7B \r")!!, 0f)
        assertEquals("while searching", 101f, decode(Reading.MAP, "SEARCHING...\r410B65\r")!!, 0f)
        assertEquals("no line end after searching", 101f, decode(Reading.MAP, "SEARCHING...410B65\r")!!, 0f)
        assertEquals("the first of two computers", 101f, decode(Reading.MAP, "410B65\r410B00\r")!!, 0f)
        assertEquals(13.1f, decode(Reading.VOLTS, "4142332C")!!, 0.001f)
        assertEquals(0f, decode(Reading.TRIM_LONG, "410780")!!, 0f)
        for (bad in listOf("NO DATA", "", "?", "UNABLE TO CONNECT", "410C1A", "410D32", "410CZZZZ")) assertNull(bad, decode(Reading.RPM, bad))
        assertNull("not from the car", decode(Reading.HEIGHT, "410B65"))
    }

    @Test fun knowsWhatTheCarOffers() {
        // The example of the standard: 01, 03-07, 0C-0F, 11, 13-15, 1C, 1F, 20
        assertEquals(setOf(1, 3, 4, 5, 6, 7, 0xC, 0xD, 0xE, 0xF, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20), offered("4100BE1FA813", 0))
        assertEquals(setOf(0x21, 0x40), offered("412080000001", 0x20))
        assertEquals(emptySet<Int>(), offered("NO DATA", 0))
    }

    @Test fun slowValuesTakeTurns() {
        val all = listOf(Reading.MAP, Reading.WATER, Reading.RPM, Reading.INTAKE)
        assertEquals(listOf(Reading.MAP, Reading.RPM, Reading.WATER), askNow(all, 0))
        assertEquals(listOf(Reading.MAP, Reading.RPM, Reading.INTAKE), askNow(all, 1))
        assertEquals(emptyList<Reading>(), askNow(emptyList(), 5))
    }

    @Test fun asksAndWaitsForTheEnd() {
        class Later(val answer: String) : ByteArrayInputStream(answer.toByteArray()) {
            var asked = false
            override fun available() = if (asked) super.available() else 0
        }
        val from = Later("41 0C 1A F8 \r\r>")
        val to = object : ByteArrayOutputStream() { override fun flush() { from.asked = true } }
        assertEquals(1726f, decode(Reading.RPM, Elm(from, to).ask("010C"))!!, 0f)
        assertEquals("010C\r", to.toString())
        assertThrows(Elm.Silent::class.java) { Elm(ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream()).ask("010C", 30) }
    }

    @Test fun gaugesSurviveBeingSaved() {
        val pages = listOf(FirstGauges, listOf(GaugeSpec(Reading.BOOST, 2.5f, null), GaugeSpec(Reading.PUSH)))
        assertEquals(pages, readGauges(gaugesText(pages)))
        assertEquals("nothing saved", listOf(FirstGauges), readGauges(""))
        assertEquals("a gauge of some later version", listOf(listOf(GaugeSpec(Reading.RPM))), readGauges("RPM:8000.0:6000.0,WARP:9:1"))
    }

    @Test fun scalesHaveRoundFigures() {
        fun step(r: Reading) = GaugeSpec(r).step()
        assertEquals(50f, step(Reading.MAP), 0.01f)
        assertEquals(1000f, step(Reading.RPM), 0.01f)
        assertEquals(10f, step(Reading.THROTTLE), 0.01f)
        assertEquals(0.5f, step(Reading.BOOST), 0.001f)
        // Every scale ends on a figure, and starts on one
        for (r in Reading.entries) GaugeSpec(r).let { val n = (it.max - r.min) / it.step(); assertEquals(r.name, n, Math.round(n).toFloat(), 0.01f); assertTrue(r.name, n in 4f..11f) }
        assertEquals("not 110, which has no round step", 120f, GaugeSpec(Reading.THROTTLE).stretched(true).max, 0.01f)
        assertEquals("the warning comes along", 60f, generateSequence(GaugeSpec(Reading.INTAKE)) { it.stretched(false) }.first { it.max <= 60.1f }.warn!!, 0.01f)
    }

    @Test fun morePlacesGetNewGauges() {
        assertEquals(FirstGauges.take(3), resized(FirstGauges, 3))
        val eight = resized(FirstGauges, 8)
        assertEquals(FirstGauges, eight.take(6))
        assertEquals(8, eight.map { it.reading }.toSet().size)
    }

    @Test fun backLeadsWhereOneCameFrom() {
        val t = Trail()
        t.leave(Page.HOME, Page.MAP); t.leave(Page.MAP, Page.TRIP); t.leave(Page.TRIP, Page.GAUGE)
        assertEquals(Page.TRIP, t.back()); assertEquals(Page.MAP, t.back()); assertEquals(Page.HOME, t.back())
        assertEquals("never stuck", Page.HOME, t.back())
        t.leave(Page.HOME, Page.NAV); t.leave(Page.NAV, Page.PICK); t.leave(Page.PICK, Page.TRIP)
        assertEquals("not to a list to choose from", Page.NAV, t.back())
        t.leave(Page.NAV, Page.HOME)
        assertEquals("home starts anew", Page.HOME, t.back())
    }
}
