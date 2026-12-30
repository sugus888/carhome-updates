package app.carhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(110, cams.count { !it.mobile })
        val m6 = cams.filter { it.motorway == true }
        assertEquals(16, m6.size)
        assertTrue("M6 cameras stand on the M6", m6.all { r.find(it.lat, it.lon, it.heading!!.toDouble())?.watched == true })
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
        val toll = cam.copy(motorway = true)
        assertEquals(toll, Camera.parse(toll.toCsv()))
        assertNull("on the highway beside the motorway", cameraAhead(listOf(toll), 13.75, 100.5, 0.0, 600.0, motorway = false))
        assertEquals(toll, cameraAhead(listOf(toll), 13.75, 100.5, 0.0, 600.0, motorway = true)?.camera)
        assertEquals("not known which road", toll, cameraAhead(listOf(toll), 13.75, 100.5, 0.0, 600.0)?.camera)
    }

    @Test fun cameraStaysThroughBendsUntilPassed() {
        val cam = Camera(13.80, 100.5, heading = 0)
        val watch = CameraWatch()
        fun at(lat: Double, heading: Double = 0.0, lon: Double = 100.5, speed: Double = 90.0) = watch.onFix(listOf(cam), lat, lon, heading, speed)
        assertNull("more than 3 km", at(13.770))
        assertNull("seen once", at(13.7740))
        assertNull("seen twice", at(13.7743))
        assertEquals(2824.0, at(13.7746)!!.metres, 30.0)
        assertEquals("a bend that points elsewhere", cam, at(13.776, heading = 70.0)?.camera)
        assertEquals("waiting at a light", cam, at(13.776, speed = 0.0)?.camera)
        assertEquals("almost there", 111.0, at(13.799)!!.metres, 3.0)
        assertNull("passed", at(13.801))
    }

    @Test fun cameraIsDroppedWhenTheCarTurnsOff() {
        val cam = Camera(13.80, 100.5)
        val watch = CameraWatch()
        for (n in 0..3) watch.onFix(listOf(cam), 13.776 + n * 0.0003, 100.5, 0.0, 90.0)
        assertEquals(cam, watch.onFix(listOf(cam), 13.777, 100.501, 90.0, 90.0)?.camera)
        assertNull(watch.onFix(listOf(cam), 13.777, 100.52, 90.0, 90.0))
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

    @Test fun aMovedCameraKeepsItsDirectionAndLimit() {
        val moved = Camera(14.66, 101.45, 51, 80, confirmed = false, motorway = true).movedTo(14.662, 101.452)
        assertEquals(Camera(14.662, 101.452, 51, 80, confirmed = true, mine = true, motorway = true), moved)
        assertEquals(moved, Camera.parse(moved.toCsv(), mine = true))
    }

    @Test fun nearestCameraIsOnTheDriversSide() {
        val coming = Camera(14.6601, 101.45, 233)
        val mine = Camera(14.662, 101.45, 51)
        assertEquals(mine, nearestCamera(listOf(coming, mine), 14.66, 101.45, 45.0))
        assertNull(nearestCamera(listOf(coming), 14.66, 101.45, 45.0))
        assertEquals(coming, nearestCamera(listOf(coming, mine), 14.66, 101.45, null))
    }

    @Test fun plateOfAPrivateBuild() {
        assertEquals(Plate("1กก 1234", "ขอนแก่น"), readPlate("1กก 1234\r\nขอนแก่น\n"))
        assertEquals(Plate("1กก 1234"), readPlate("1กก 1234"))
        assertNull(readPlate("\n"))
    }

    @Test fun theSongShownIsTheOnePlaying() {
        fun who(now: String?, vararg playing: String) = whoPlays(now, listOf("youtube", "bluetooth"), { a, b -> a == b }) { it in playing }
        assertEquals("starting over Bluetooth takes over from a paused video", "bluetooth", who("youtube", "bluetooth"))
        assertEquals("youtube", who("youtube", "youtube", "bluetooth"))
        assertEquals("a pause changes nothing", "bluetooth", who("bluetooth"))
        assertEquals("youtube", who("gone"))
        assertNull(whoPlays("x", emptyList<String>(), { a, b -> a == b }) { true })
    }

    @Test fun linkAppsOfTheBoxAreKnownByName() {
        assertTrue(isLinkApp("com.example.box", "CarPlay"))
        assertTrue(isLinkApp("com.zjinnova.zlink", "ZLINK"))
        assertTrue(isLinkApp("com.example.a", "Car Kit"))
        assertFalse(isLinkApp("com.google.android.apps.maps", "Maps"))
        assertFalse(isLinkApp("com.android.settings", "Settings"))
    }
}
