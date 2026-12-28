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
            listOf(5001.0, 5000.0, 3001.0, 3000.0, 1001.0, 1000.0, 0.0).map { cameraStage(it) },
        )
        assertEquals(listOf("5 กิโลเมตร", "4.8 กิโลเมตร", "1 กิโลเมตร", "950 เมตร"), listOf(4990.0, 4800.0, 990.0, 940.0).map { spokenDistance(it) })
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
}
