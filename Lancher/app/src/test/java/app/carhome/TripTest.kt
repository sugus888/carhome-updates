package app.carhome

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class TripTest {
    private val tracker = TripTracker()
    private var t = 0L

    private fun drive(seconds: Int, kmh: Double) = repeat(seconds) {
        t += 1000
        tracker.onFix(Fix(t, kmh / 3.6, 13.75, 100.5))
    }

    @Test fun distanceAndTimes() {
        drive(1, 72.0)
        drive(100, 72.0)
        assertEquals(2000.0, tracker.trip.distanceM, 0.1)
        assertEquals(100_000, tracker.trip.movingMs)
        assertEquals(72.0, tracker.trip.averageKmh, 0.1)
    }

    @Test fun nineSecondStopIsIgnored() {
        drive(20, 40.0); drive(9, 0.0); drive(20, 40.0)
        assertEquals(0, tracker.trip.stops)
        assertEquals(0, tracker.trip.stoppedMs)
        assertEquals(1, tracker.trip.segments.size)
    }

    @Test fun tenSecondStopCountsFromItsFirstSecond() {
        drive(20, 40.0); drive(10, 0.0)
        assertEquals(1, tracker.trip.stops)
        assertEquals(10_000, tracker.trip.stoppedMs)
        drive(5, 0.0); drive(20, 40.0)
        assertEquals(1, tracker.trip.stops)
        assertEquals(15_000, tracker.trip.stoppedMs)
        assertEquals(listOf(false, true, false), tracker.trip.segments.map { it.stopped })
        assertEquals(tracker.trip.elapsedMs, tracker.trip.segments.sumOf { it.ms })
    }

    @Test fun gpsJitterWhileParkedAddsNoDistance() {
        drive(60, 1.5)
        assertEquals(0.0, tracker.trip.distanceM, 0.0)
        assertEquals(0.0, tracker.speedKmh, 0.0)
    }

    @Test fun oneHardBrakeIsCountedOnce() {
        drive(10, 80.0); drive(1, 65.0); drive(1, 50.0); drive(1, 35.0); drive(10, 35.0)
        assertEquals(1, tracker.trip.hardBrakes)
        assertEquals(0, tracker.trip.hardAccels)
    }

    @Test fun tunnelUsesStraightLine() {
        tracker.onFix(Fix(0, 20.0, 13.75, 100.5))
        tracker.onFix(Fix(60_000, 20.0, 13.76, 100.5))
        assertEquals(1112.0, tracker.trip.distanceM, 5.0)
        assertEquals(0, tracker.trip.stoppedMs)
    }

    @Test fun longGapAndOldFixesAreIgnored() {
        drive(5, 60.0)
        val before = tracker.trip
        tracker.onFix(Fix(t - 500, 30.0, 13.75, 100.5))
        tracker.onFix(Fix(t + 3_600_000, 0.0, 13.75, 100.5))
        assertEquals(before, tracker.trip)
    }

    @Test fun openingShowOnlyAfterStartOrSleep() {
        assertFalse("never left", Intro.startsAnew(-1, 9_000_000))
        assertFalse("hours on the map, awake", Intro.startsAnew(5_000, 5_000))
        assertTrue("parked for a while", Intro.startsAnew(5_000, 5_000 + 11 * 60_000L))
    }

    @Test fun skyFollowsWeatherAndSun() {
        assertEquals(SkyKind.CLEAR, skyKind(0)); assertEquals(SkyKind.DRIZZLE, skyKind(61)); assertEquals(SkyKind.RAIN, skyKind(65)); assertEquals(SkyKind.STORM, skyKind(95))
        assertNull(skyKind(42))
        for (code in 0..99) if (skyText(code) != null) assertNotNull("$code has words but no look", skyKind(code))
        fun red(utc: String) = redness(sunHeight(13.75, 100.5, Instant.parse(utc).toEpochMilli()))
        assertEquals("noon", 0f, red("2026-12-28T05:00:00Z"), 0f)
        assertEquals("midnight", 0f, red("2026-12-28T17:00:00Z"), 0f)
        assertTrue("sunset", red("2026-12-28T10:55:00Z") > 0.7f)
    }

    @Test fun bangkokDaylight() {
        fun day(utc: String) = isDaylight(13.75, 100.5, Instant.parse(utc).toEpochMilli())
        // 28 Dec: sunrise about 06:41, sunset about 17:58 local (UTC+7)
        assertFalse(day("2026-12-27T23:30:00Z"))
        assertTrue(day("2026-12-27T23:50:00Z"))
        assertTrue(day("2026-12-28T10:50:00Z"))
        assertFalse(day("2026-12-28T11:10:00Z"))
    }

    @Test fun gaugeColours() {
        for (night in listOf(true, false)) {
            val (blue, green, orange, red) = listOf(0f, 70f, 110f, 140f).map { speedColor(it, night) }
            assertEquals(4, setOf(blue, green, orange, red).size)
            assertEquals(listOf(blue, green, green, orange, orange, red), listOf(49f, 50f, 90f, 100f, 119f, 120f).map { speedColor(it, night) })
        }
    }

    @Test fun paceSteps() {
        assertEquals(Pace.OK, pace(200.0, null))
        assertEquals(listOf(Pace.OK, Pace.NEAR, Pace.NEAR, Pace.AT, Pace.AT, Pace.OVER), listOf(79.9, 80.0, 89.9, 90.0, 92.9, 93.0).map { pace(it, 90) })
    }

    @Test fun cameraWarningHasThreeStages() {
        assertEquals(
            listOf(null, CameraStage.FAR, CameraStage.FAR, CameraStage.NEAR, CameraStage.NEAR, CameraStage.CLOSE, CameraStage.CLOSE),
            listOf(3001.0, 3000.0, 1001.0, 1000.0, 301.0, 300.0, 0.0).map { cameraStage(it) },
        )
    }

    @Test fun beepsStayCleanOnTopOfMusic() {
        for (b in Beep.entries) {
            val sound = beeps(b.times, b.hertz)
            assertTrue(sound.maxOf { kotlin.math.abs(it.toInt()) } in 10_000..14_000)
            assertEquals("no click at the start", 0, sound.first().toInt())
            // No step larger than the tone itself makes
            val most = 2 * Math.PI * b.hertz / BEEP_RATE * 0.4 * Short.MAX_VALUE * 1.1
            assertTrue(b.name, sound.toList().zipWithNext().all { (x, y) -> kotlin.math.abs(y - x) <= most })
            // As many tones as asked for: each one starts out of silence
            val loud = sound.toList().chunked(BEEP_RATE / 100) { part -> part.any { it.toInt() != 0 } }
            assertEquals(b.times, loud.indices.count { loud[it] && (it == 0 || !loud[it - 1]) })
        }
    }

    @Test fun fuelGauge() {
        assertEquals(16.0, kmPerLitreFromGauge(320.0, 40, 0.5)!!, 0.001)
        assertEquals(20.0, litresLeft(40, 320.0, 16.0)!!, 0.001)
        assertEquals(0.0, litresLeft(40, 900.0, 16.0)!!, 0.001)
        assertNull(litresLeft(40, 100.0, null))
    }

    @Test fun fuelEconomy() {
        assertEquals(16.0, kmPerLitre(480.0, 30.0)!!, 0.001)
        assertNull(kmPerLitre(0.0, 30.0))
    }

    @Test fun directionFromTheWayTravelled() {
        fun drive(given: Float?) = TripTracker(Trip()).apply {
            repeat(5) { onFix(Fix(it * 1000L, 15.0, 13.8, 100.5 + it * 0.00014, bearing = given)) }
        }.bearing!!
        assertEquals("east", 90f, drive(null), 1f)
        assertEquals("a chip stuck at north", 90f, drive(0f), 1f)
        assertEquals("a working chip is believed", 80f, drive(80f), 0f)
    }

    @Test fun ownerAwayIsToldInWords() {
        assertEquals("เจ้าของเพิ่งออกไปไม่ถึง 1 นาที", awayText(0))
        assertEquals("เจ้าของออกไปแล้ว 59 นาที", awayText(59))
        assertEquals("เจ้าของออกไปแล้ว 1 ชม. 5 นาที", awayText(65))
    }

    @Test fun signalsAreNeverGuessed() {
        assertEquals(listOf(0, 1, 1, 2, 3, 4), listOf(gpsBars(false, 3f), gpsBars(true, null), gpsBars(true, 40f), gpsBars(true, 20f), gpsBars(true, 10f), gpsBars(true, 4f)))
        assertEquals(listOf(null, 0, 60, 100), listOf(fromFive(-1, 100), fromFive(0, 100), fromFive(3, 100), fromFive(5, 100)))
        assertEquals(4, fromFive(5, 4))
    }

    @Test fun `the obd lamp is lit only for a chosen adapter`() {
        assertEquals(null, obdLamp(false, ObdState.LIVE))
        assertEquals(null, obdLamp(true, ObdState.GUESS))
        assertEquals(4, listOf(ObdState.LIVE, ObdState.NO_CAR, ObdState.NO_ADAPTER, ObdState.OFF).map { obdLamp(true, it) }.toSet().size)
        assertEquals(listOf(false, false, false, true), listOf(null, Obd.DEMO, Obd.GUESS, Obd.WIFI).map { Obd.isAdapter(it) })
    }

    @Test fun carTurnsWithTheRoad() {
        // The map decides in a wide curve, the car itself at a junction
        org.junit.Assert.assertEquals(0.002f, bendShown(0.002f, 0.004f), 0f)
        org.junit.Assert.assertEquals(-0.05f, bendShown(0.001f, -0.05f), 0f)
        org.junit.Assert.assertEquals(0.001f, bendShown(0f, 0.001f), 0f)
        org.junit.Assert.assertEquals(0f, carTurn(0.0001f), 0f)
        org.junit.Assert.assertTrue(carTurn(0.002f) in 2.5f..4f && carTurn(-0.1f) >= -12f && carTurn(-0.1f) < -10f)
        // Turned to the right, the back of the car swings to the left and its right corner comes nearer
        val at = onTurned(androidx.compose.ui.geometry.Offset(0f, 67f), 10f, 750f)
        org.junit.Assert.assertTrue(at.x < -30 && slant(10f, 750f) > 0)
        org.junit.Assert.assertEquals(67f, onTurned(androidx.compose.ui.geometry.Offset(0f, 67f), 0f, 750f).y, 0.01f)
    }

    @Test
    fun speedingUpFillsTheBarBeforeBraking() {
        assertEquals(1f, accelShare(1.5), 0.001f)
        assertEquals(0.5f, accelShare(0.75), 0.001f)
        assertEquals(-0.75f, accelShare(-1.5), 0.001f)
        assertEquals(-1f, accelShare(-2.0), 0.001f)
        assertEquals(1f, accelShare(4.0), 0.001f)
        assertEquals(0f, accelShare(0.0), 0.001f)
    }

    @Test fun `the map of the phone ends without a step above its icons`() {
        for (right in 0..200 step 4) for (up in 12..300 step 4) assertTrue(kotlin.math.abs(phoneShows(right.toFloat(), up + 4f) - phoneShows(right.toFloat(), up.toFloat())) < 0.06f)
        assertEquals(0f, phoneShows(0f, 50f), 0f)
        assertTrue(phoneShows(46f, 46f) > 0.6f)
    }

    @Test fun `a swipe goes through the pages in their order and stops at both ends`() {
        assertEquals(Tab.MAP, tabBeside(Tab.HOME, 1))
        assertEquals(Tab.APPS, tabBeside(Tab.GAUGE, 1))
        assertEquals(Tab.AUTO, tabBeside(Tab.APPS, 1))
        assertNull(tabBeside(Tab.AUTO, 1))
        assertNull(tabBeside(Tab.HOME, -1))
        assertEquals(Tab.TRIP, tabBeside(null, 1))
    }
}
