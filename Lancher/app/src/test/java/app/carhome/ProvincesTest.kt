package app.carhome

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ProvincesTest {
    private val provinces = Provinces(File("src/main/assets/provinces.bin").readBytes())

    @Test fun knowsTheProvinceOfATown() {
        mapOf(
            (13.7563 to 100.5018) to 10, (18.7883 to 98.9853) to 50, (7.8804 to 98.3923) to 83, (14.3532 to 100.5689) to 14,
            (13.3611 to 100.9847) to 20, (12.9236 to 100.8825) to 20, (14.9799 to 102.0978) to 30, (16.4322 to 102.8236) to 40,
            (17.4138 to 102.7870) to 41, (7.0086 to 100.4747) to 90, (15.2287 to 104.8564) to 34, (13.8591 to 100.5217) to 12,
            (9.5120 to 100.0136) to 84, (6.4264 to 101.8231) to 96,
        ).forEach { (place, iso) -> assertEquals("$place", iso, provinces.at(place.first, place.second)) }
    }

    @Test fun everyProvinceHasAName() {
        assertEquals(77, ProvinceNames.size)
        assertEquals("เชียงใหม่", ProvinceNames[provinces.at(18.7883, 98.9853)])
    }

    @Test fun abroadAndAtSeaThereIsNone() {
        assertNull("Vientiane", provinces.at(17.9757, 102.6331))
        assertNull("Gulf of Thailand", provinces.at(10.5, 101.0))
        assertNull(provinces.at(0.0, 0.0))
    }
}
