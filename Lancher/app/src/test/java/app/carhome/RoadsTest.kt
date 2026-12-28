package app.carhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RoadsTest {
    /** One cell at 13.75, 100.51: a one-way road going north (80) crossed by an estimated one (60). */
    private fun tiny(): Roads {
        val key = ((1_375_000 - 500_000) / 2000) * 4096 + (10_051_000 - 9_700_000) / 2000
        val b = ByteBuffer.allocate(16 + 20).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(key).putInt(0).putInt(2)
        listOf(0, -400, 0, 400).forEach { b.putShort(it.toShort()) }; b.put(80).put(1)
        listOf(-400, 0, 400, 0).forEach { b.putShort(it.toShort()) }; b.put(60).put(2)
        return Roads(b.array())
    }

    private val lat = 13.75 // centre of the cell
    private val lon = 100.51

    @Test fun picksTheRoadBeingDriven() {
        val r = tiny()
        assertEquals(Limit(80), r.find(lat, lon, 0.0))
        assertEquals(Limit(60, true), r.find(lat, lon, 90.0))
        assertEquals(Limit(60, true), r.find(lat, lon, 270.0))
        assertNull("wrong way on a one-way road", r.find(lat + 0.002, lon, 180.0))
        assertNull("50 m away", r.find(lat + 0.002, lon + 0.0005, 0.0))
        assertNull("outside the data", r.find(0.0, 0.0, 0.0))
    }

    @Test fun signIgnoresOneOddMatch() {
        val f = LimitFinder(tiny())
        repeat(2) { f.onFix(lat, lon, 0f, 50.0) }
        assertEquals(Limit(80), f.onFix(lat, lon, 90f, 50.0))
        assertEquals(Limit(60, true), f.onFix(lat, lon, 90f, 50.0))
        assertEquals("parked", Limit(60, true), f.onFix(lat, lon, 0f, 0.0))
    }

    @Test fun lanesComeFromTheMap() {
        val r = Roads(File("src/main/assets/roads.bin").readBytes())
        val f = LimitFinder(r)
        assertNull("the tiny map does not say", tiny().run { lanes(segment(lat, lon, 0.0)) })
        val cells = (0..400).mapNotNull { r.segment(13.70 + it * 0.0005, 100.5493, 0.0).takeIf { s -> s >= 0 }?.let(r::lanes) }
        assertTrue("$cells", cells.isNotEmpty() && cells.all { it.count in 1..7 })
        assertNull(f.lanes)
    }

    @Test fun shippedRoadsAreUsable() {
        val r = Roads(File("src/main/assets/roads.bin").readBytes())
        // 500 random signed spots from the same OpenStreetMap extract, with the driving direction
        val spots = File("src/test/resources/signs.csv").readLines().map { l -> l.split(',').map { it.toDouble() } }
        val wrong = spots.filter { (lat, lon, heading, limit) -> r.find(lat, lon, heading)?.takeIf { !it.estimated }?.kmh != limit.toInt() }
        println("wrong signs: ${wrong.size} of ${spots.size}")
        assertTrue("${wrong.size} wrong, e.g. ${wrong.take(5)}", wrong.size <= 10)
        val cams = File("src/main/assets/cameras.csv").readLines().mapNotNull { Camera.parse(it) }
        assertEquals(94, cams.count { !it.mobile })
        assertEquals(10, cams.count { it.mobile })
        assertEquals("the M6 trial limit", Limit(80, watched = true), r.find(14.77794, 101.52266, 15.0))
        assertTrue(cams.all { it.lat in 5.0..21.0 && it.lon in 97.0..106.0 })
    }

    @Test fun camerasOnlyAhead() {
        val cam = Camera(13.754, 100.5, heading = 0)
        val list = listOf(cam)
        assertEquals(445.0, cameraAhead(list, 13.75, 100.5, 0.0, 600.0)!!.metres, 2.0)
        assertNull("behind", cameraAhead(list, 13.758, 100.5, 0.0, 600.0))
        assertNull("other direction", cameraAhead(list, 13.758, 100.5, 180.0, 600.0))
        assertNull("too far", cameraAhead(list, 13.745, 100.5, 0.0, 600.0))
        assertNull("parallel road", cameraAhead(list, 13.75, 100.503, 0.0, 600.0))
        assertEquals(cam, Camera.parse(cam.toCsv()))
    }

    @Test fun cameraStaysThroughBendsUntilPassed() {
        val cam = Camera(13.80, 100.5, heading = 0)
        val watch = CameraWatch()
        fun at(lat: Double, heading: Double = 0.0, lon: Double = 100.5, speed: Double = 90.0) = watch.onFix(listOf(cam), lat, lon, heading, speed)
        assertNull("more than 5 km", at(13.750))
        assertNull("seen once", at(13.757))
        assertNull("seen twice", at(13.7573))
        assertEquals(4720.0, at(13.7576)!!.metres, 30.0)
        assertEquals("a bend that points elsewhere", cam, at(13.765, heading = 70.0)?.camera)
        assertEquals("waiting at a light", cam, at(13.765, speed = 0.0)?.camera)
        assertEquals("almost there", 111.0, at(13.799)!!.metres, 3.0)
        assertNull("passed", at(13.801))
    }

    @Test fun cameraIsDroppedWhenTheCarTurnsOff() {
        val cam = Camera(13.80, 100.5)
        val watch = CameraWatch()
        for (n in 0..3) watch.onFix(listOf(cam), 13.765 + n * 0.0003, 100.5, 0.0, 90.0)
        assertEquals(cam, watch.onFix(listOf(cam), 13.766, 100.501, 90.0, 90.0)?.camera)
        assertNull(watch.onFix(listOf(cam), 13.766, 100.52, 90.0, 90.0))
    }

    @Test fun checkpointsAreKeptApart() {
        val stop = Camera(13.758, 100.5, heading = null, mobile = true)
        assertEquals(stop, Camera.parse(stop.toCsv()))
        assertEquals("a line saved by version 0.2", false, Camera.parse("13.754,100.5,0,90,1")!!.mobile)
    }

    @Test fun mapCellsAreReadWholeAndApart() {
        fun line(kind: Int, name: String, vararg p: Int) = java.io.ByteArrayOutputStream().apply {
            val n = name.toByteArray()
            write(kind); write(p.size / 2); write(n.size); write(n)
            p.forEach { write(it and 255); write(it shr 8 and 255) }
        }.toByteArray()
        val first = line(0, "พระราม 9", -5, 10, 300, -400) + line(4, "", 0, 0, 1, 1)
        val last = line(5, "", 7, 8, 9, 10)
        val head = 4 + 2 * 8 + 4
        val file = java.nio.ByteBuffer.allocate(head + first.size + last.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(2).putInt(100).putInt(head).putInt(200).putInt(head + first.size).putInt(head + first.size + last.size).put(first).put(last)
        val map = MapFile(file)
        assertEquals(listOf("พระราม 9", ""), map.lines(100).map { it.name })
        assertEquals(listOf<Short>(-5, 10, 300, -400), map.lines(100)[0].points.toList())
        assertEquals(listOf(5), map.lines(200).map { it.kind })
        listOf(1, 150, 900).forEach { assertTrue(map.lines(it).isEmpty()) }
    }

    @Test fun ownSignHoldsOnlyOnItsRoad() {
        val sign = Sign(lat, lon, 0, 90, 80)
        assertEquals(sign, Sign.parse(sign.toCsv()))
        assertEquals(sign, signHere(listOf(sign), lat + 0.02, lon, 10.0, 80))
        assertNull("too far", signHere(listOf(sign), lat + 0.04, lon, 0.0, 80))
        assertNull("other way", signHere(listOf(sign), lat, lon, 180.0, 80))
        assertNull("the map says something new", signHere(listOf(sign), lat, lon, 0.0, 60))
    }

    @Test fun speedAimsAheadButStopsAtZero() {
        assertEquals(0f, speedTarget(Drive(gps = true, speedKmh = 0.0, accel = 2.0)))
        assertEquals(0f, speedTarget(Drive(gps = true, speedKmh = 3.0, accel = -4.0)))
        assertEquals(51.8f, speedTarget(Drive(gps = true, speedKmh = 50.0, accel = 1.0)), 0.01f)
        assertEquals(0f, speedTarget(Drive(gps = false, speedKmh = 50.0)))
    }

    @Test fun dividerKeepsRoomOnBothSides() {
        assertEquals(560, panelWidth(560, 1280))
        assertEquals(380, panelWidth(100, 1280))
        assertEquals(793, panelWidth(1200, 1280))
        assertEquals("the equal split pulls", 640, panelWidth(630, 1280, snap = true))
        assertEquals(560, panelWidth(570, 1280, snap = true))
        assertEquals(600, panelWidth(600, 1280, snap = true))
        assertEquals(634, panelWidth(900, 1024))
    }
}
