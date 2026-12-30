package app.carhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PretendTest {
    private val car = Pretend(30 * 60_000L, 32f, Random(1))
    private var kmh = 0f

    /** Drives on for [seconds] at [accel], heard once a second as from GPS. */
    private fun drive(seconds: Int, accel: Float, to: Float = 200f): List<Map<Reading, Float>> = (0 until seconds).flatMap {
        val was = kmh
        kmh = (kmh + accel * 3.6f).coerceIn(0f, to)
        val heard = if (kmh == was) 0f else accel
        List(10) { car.step(kmh, heard, 0.1f) }
    }

    private fun List<Map<Reading, Float>>.of(r: Reading) = map { it.getValue(r) }

    @Test
    fun aWholeDriveIsBelievable() {
        val standing = drive(20, 0f)
        assertTrue(standing.of(Reading.RPM).takeLast(50).all { it in 700f..900f })
        assertTrue(standing.last().getValue(Reading.BOOST) < -0.5f)

        val away = drive(14, 2f, 100f)
        assertTrue("revs ${away.of(Reading.RPM).max()}", away.of(Reading.RPM).max() in 3000f..6200f)
        assertTrue("boost ${away.of(Reading.BOOST).max()}", away.of(Reading.BOOST).max() in 0.5f..1.3f)

        val cruise = drive(40, 0f).takeLast(200)
        assertTrue("cruise ${cruise.last()}", cruise.of(Reading.RPM).all { it in 1900f..2100f })
        assertTrue(cruise.of(Reading.BOOST).all { it in -0.4f..0.2f })
        assertEquals(100f, cruise.last().getValue(Reading.SPEED), 0.5f)

        val braking = drive(8, -3f)
        assertEquals(0f, braking[40].getValue(Reading.BURN), 0.01f)
        assertTrue(braking[40].getValue(Reading.BOOST) < -0.6f)

        val end = drive(40, -3f).last()
        assertTrue("end $end", end.getValue(Reading.RPM) in 700f..900f && end.getValue(Reading.WATER) in 80f..98f)
    }

    @Test
    fun nothingJumps() {
        val all = drive(5, 0f) + drive(12, 2.5f, 110f) + drive(20, 0f) + drive(10, -4f) + drive(10, 0f)
        for ((a, b) in all.zipWithNext()) {
            assertTrue("${a[Reading.RPM]} to ${b[Reading.RPM]}", kotlin.math.abs(a.getValue(Reading.RPM) - b.getValue(Reading.RPM)) < 1300)
            assertTrue(kotlin.math.abs(a.getValue(Reading.WATER) - b.getValue(Reading.WATER)) < 0.3f)
        }
        for (r in Reading.entries) for (v in all.mapNotNull { it[r] }) assertTrue("$r $v", v >= r.min - 1 && v <= r.max)
    }

    @Test
    fun theFuelLeftIsNeverInvented() = assertFalse(Reading.FUEL in car.step(0f, 0f, 0.1f))

    @Test
    fun aPageOpenedOnTheRoadShowsTheRightGearAtOnce() {
        val now = car.also { it.settle(90f) }.step(90f, 0f, 0.1f)
        assertTrue("$now", now.getValue(Reading.RPM) in 1700f..1900f)
    }

    @Test
    fun aCarJustStartedIsCold() {
        val cold = Pretend(0, 30f, Random(1)).step(0f, 0f, 0.1f)
        assertTrue(cold.getValue(Reading.WATER) < 35 && cold.getValue(Reading.RPM) < 1400)
    }
}
