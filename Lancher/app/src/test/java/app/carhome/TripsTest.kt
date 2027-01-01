package app.carhome

import org.junit.Assert.*
import org.junit.Test

class TripsTest {
    private val hour = 3_600_000L
    private val minute = 60_000L

    @Test fun aTripComesBackFromTheFileAsItWas() {
        val trip = PastTrip(1_798_000_000_000, 1_798_010_000_000, 536_800.0, 9 * hour, hour, 7, 143.0, 2, 1, 10, 40)
        assertEquals(trip, PastTrip.parse(trip.toCsv()))
        val unknown = trip.copy(from = null, to = null)
        assertEquals(unknown, PastTrip.parse(unknown.toCsv()))
    }

    @Test fun aBrokenLineIsLeftOut() {
        assertNull(PastTrip.parse(""))
        assertNull(PastTrip.parse("1,2,3"))
    }

    @Test fun aLongStopEndsTheTripAndAShortOneDoesNot() {
        val end = 1_798_000_000_000
        assertFalse(isNewTrip(end, end + hour))
        assertTrue(isNewTrip(end, end + 6 * hour))
        assertFalse(isNewTrip(0, end))
    }

    @Test fun theSignWaitsForBothTheCarAndTheUser() {
        val pet = Pet(told = true)
        assertFalse(petSignDue(pet, 1 * minute, 10 * minute))
        assertFalse(petSignDue(pet, 10 * minute, 1 * minute))
        assertTrue(petSignDue(pet, 2 * minute, 2 * minute))
        assertFalse(petSignDue(pet.copy(afterMin = 5), 2 * minute, 2 * minute))
        assertFalse(petSignDue(pet.copy(afterMin = 0), hour, hour))
        assertFalse(petSignDue(Pet(), hour, hour))
    }

    @Test fun waysAndWinds() {
        assertEquals("ก → ข", wayText("ก", "ข"))
        assertEquals("ก", wayText("ก", "ก"))
        assertEquals("", wayText(null, null))
        assertEquals("เหนือ", windText(0))
        assertEquals("เหนือ", windText(350))
        assertEquals("ตะวันออก", windText(90))
        assertEquals("ตะวันตกเฉียงเหนือ", windText(315))
    }
}
