package app.carhome

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AheadTest {
    /** North at 80 from 13.746 to 13.75; from there on [second] with a limit of [limit]. */
    private fun road(second: List<Int>, limit: Int, flags: Int = 1): Roads {
        val key = ((1_375_000 - 500_000) / 2000) * 4096 + (10_051_000 - 9_700_000) / 2000
        val b = ByteBuffer.allocate(16 + 20).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(key).putInt(0).putInt(2)
        listOf(0, -400, 0, 0).forEach { b.putShort(it.toShort()) }; b.put(80).put(1)
        second.forEach { b.putShort(it.toShort()) }; b.put(limit.toByte()).put(flags.toByte())
        return Roads(b.array())
    }

    @Test fun straightRoadDoesNotBend() {
        val a = road(listOf(0, 0, 0, 400), 80).ahead(13.7497, 100.51, 0.0, 70.0)!!
        assertEquals(0f, a.bend, 0.0001f)
        assertNull(a.lower)
    }

    @Test fun bendsAreSeenBeforeTheCarTurns() {
        val right = road(listOf(0, 0, 200, 345), 80).ahead(13.7497, 100.51, 0.0, 70.0)!!
        val left = road(listOf(0, 0, -200, 345), 80).ahead(13.7497, 100.51, 0.0, 70.0)!!
        assertTrue("right ${right.bend}", right.bend > 0.006f)
        assertTrue("left ${left.bend}", left.bend < -0.006f)
    }

    @Test fun lowerLimitIsToldInTime() {
        val at80 = road(listOf(0, 0, 0, 400), 60)
        assertEquals(60, at80.ahead(13.7485, 100.51, 0.0, 78.0)!!.lower!!.kmh)
        assertEquals(170.0, at80.ahead(13.7485, 100.51, 0.0, 78.0)!!.lower!!.metres.toDouble(), 20.0)
        assertNull("slow enough already", at80.ahead(13.7485, 100.51, 0.0, 50.0)!!.lower)
        assertNull("only a guess", road(listOf(0, 0, 0, 400), 60, 3).ahead(13.7485, 100.51, 0.0, 78.0)!!.lower)
    }

    @Test fun shippedRoadsAreFollowedQuickly() {
        val r = Roads(File("src/main/assets/roads.bin").readBytes())
        val spots = File("src/test/resources/signs.csv").readLines().map { l -> l.split(',').map { it.toDouble() } }
        repeat(2) { spots.forEach { (lat, lon, h) -> r.ahead(lat, lon, h, 100.0) } }
        val began = System.nanoTime()
        val all = spots.mapNotNull { (lat, lon, h) -> r.ahead(lat, lon, h, 100.0) }
        println("ahead: ${(System.nanoTime() - began) / 1e6 / spots.size} ms each, ${all.count { it.lower != null }} lower limits of ${all.size}")
        assertTrue(all.size > 450)
        assertTrue("wild bends", all.count { kotlin.math.abs(it.bend) > 0.014f } < all.size / 8)
    }

    @Test fun speedIsMentionedNowAndThen() {
        val limit = Limit(90)
        val w = SpeedWatch()
        fun count(limit: Limit?, speed: Double, camera: Boolean, from: Int) = (from until from + 60).count { w.onFix(speed, limit, camera, it * 1000L) }
        assertEquals("once, then again after 45 s", 2, count(limit, 100.0, false, 0))
        assertEquals("much more with a camera", 8, count(limit, 100.0, true, 100), )
        assertEquals("a little over is fine", 0, count(limit, 92.0, false, 300))
        assertEquals("a guessed limit", 0, count(Limit(90, estimated = true), 100.0, false, 400))
        assertEquals("one odd fix", 0, (500 until 560).count { w.onFix(if (it % 5 == 0) 120.0 else 80.0, limit, false, it * 1000L) })
    }
}
