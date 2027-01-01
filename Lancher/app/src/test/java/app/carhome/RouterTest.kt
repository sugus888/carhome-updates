package app.carhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** On the real map, between landmarks anybody knows. */
class RouterTest {
    private val router = Router(RandomAccessFile(File("src/main/assets/graph.bin"), "r").use { GraphFile(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())) })

    private val monument = 13.7649 to 100.5383 // Victory Monument, Bangkok
    private val korat = 14.9747 to 102.0983 // Thao Suranari
    private val khonKaen = 16.4322 to 102.8236

    private fun go(a: Pair<Double, Double>, b: Pair<Double, Double>, heading: Double? = null, noToll: Boolean = false): Route {
        val began = System.nanoTime()
        val r = router.find(a.first, a.second, heading, b.first, b.second, noToll)
        assertNotNull("no way", r)
        println("%.1f km, %.0f min, %d points, %d turns, toll %s, looked at %d in %d ms".format(r!!.long / 1000, r.lasts / 60, r.x.size, r.turns.size, r.toll, router.looked, (System.nanoTime() - began) / 1_000_000))
        return r
    }

    @Test fun findsLongWaysOfTheRightLength() {
        val a = go(korat, khonKaen)
        assertTrue("${a.long}", a.long in 180_000.0..215_000.0)
        assertTrue("${a.lasts}", a.lasts / 3600 in 2.0..3.5)
        val b = go(monument, korat)
        assertTrue("${b.long}", b.long in 235_000.0..290_000.0)
        b.turns.forEach { println("  %6.1f km  %s  %s".format(it.at / 1000, it.action, it.road)) }
        assertTrue("every turn in order", b.turns.zipWithNext().all { it.first.at <= it.second.at })
        assertTrue("not a turn at every bend", b.turns.size in 5..45)
    }

    @Test fun pointsGoOnWithoutJumpsAndStaysOnDrawnRoads() {
        val r = go(korat, 14.90 to 102.05)
        assertEquals(0.0, r.metres.first(), 0.01)
        for (i in 1 until r.x.size) {
            val d = metres(r.y[i - 1] / 1e5, r.x[i - 1] / 1e5, r.y[i] / 1e5, r.x[i] / 1e5)
            assertEquals("step $i", d, r.metres[i] - r.metres[i - 1], 1.5 + d * 0.01)
            assertTrue(r.seconds[i] >= r.seconds[i - 1])
        }
        assertTrue(metres(r.y.last() / 1e5, r.x.last() / 1e5, 14.90, 102.05) < 800)
    }

    /** The short cut of leaving out small roads in between must not cost the driver much. */
    @Test fun leavingOutSmallRoadsCostsLittle() {
        val spots = listOf(korat, 14.90 to 102.05, 15.03 to 102.20, 14.88 to 101.95, 15.10 to 102.02)
        for (a in spots) for (b in spots) if (a != b) go(a, b).let { r -> assertTrue("detour", r.long < metres(a.first, a.second, b.first, b.second) * 2.2 + 2000) }
    }

    @Test fun followsTheWayAndNoticesWhenTheCarLeavesIt() {
        val r = go(korat, 14.90 to 102.05)
        val f = Follower(r)
        var i = 0
        while (i < r.x.size) {
            assertTrue("on the way at $i", f.onFix(r.y[i] / 1e5 + 0.00005, r.x[i] / 1e5, null, 5f))
            assertEquals(r.metres[i], f.at, 40.0)
            i += 3
        }
        val g = Follower(r)
        val away = (1..6).map { g.onFix(r.y[0] / 1e5 + 0.01 * it, r.x[0] / 1e5 + 0.01, null, 5f) }
        assertTrue("one odd fix is nothing", away.first())
        assertFalse(away.last())
    }

    @Test fun readsPlacesAsGoogleMapsWritesThem() {
        assertEquals(Place(14.9747, 102.0983), Place.parse("14.9747, 102.0983"))
        assertEquals(Place(14.9747, 102.0983), Place.parse("(14.9747,102.0983)"))
        assertEquals(Place(14.9747, 102.0983), Place.parse(Place(14.9747, 102.0983).toText()))
        assertNull("the other way round", Place.parse("102.0983, 14.9747"))
        assertNull(Place.parse("บ้าน"))
        assertNull(Place.parse(""))
    }
}
