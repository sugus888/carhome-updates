package app.carhome

import org.junit.Assert.*
import org.junit.Test

class HomeTest {
    // Real replies for Bangkok, 28 Dec 2026, shortened
    private val forecast = """{"latitude":13.813708,"longitude":100.50551,"elevation":4.0,"current_units":{"time":"iso8601","interval":"seconds","temperature_2m":"°C","weather_code":"wmo code"},"current":{"time":"2026-12-28T16:00","interval":900,"temperature_2m":28.6,"weather_code":1},"hourly_units":{"time":"iso8601","precipitation_probability":"%"},"hourly":{"time":["2026-12-28T16:00","2026-12-28T17:00","2026-12-28T18:00"],"precipitation_probability":[0,35,null]}}"""
    private val air = """{"latitude":13.800003,"longitude":100.5,"current_units":{"time":"iso8601","interval":"seconds","pm2_5":"μg/m³"},"current":{"time":"2026-12-28T09:00","interval":3600,"pm2_5":19.8}}"""

    @Test fun readsWeather() {
        assertEquals(Weather(28.6, 1, 35), parseForecast(forecast))
        assertEquals(19.8, parsePm25(air)!!, 0.0)
        assertEquals("below zero", -3.5, parseForecast("""{"temperature_2m": -3.5}""").tempC!!, 0.0)
    }

    @Test fun missingWeatherStaysMissing() {
        val nothing = Weather()
        assertEquals(nothing, parseForecast(""))
        assertEquals(nothing, parseForecast("""{"error":true,"reason":"Latitude must be in range"}"""))
        assertEquals(nothing, parseForecast("""{"temperature_2m":null,"weather_code":null,"precipitation_probability":[null,null]}"""))
        assertNull(parsePm25("""{"pm2_5":null}"""))
    }

    @Test fun onlyARoundedPositionIsSent() {
        listOf(forecastUrl(13.75633, 100.50177), airUrl(13.75633, 100.50177)).forEach {
            assertTrue(it, it.contains("?latitude=13.8&longitude=100.5&"))
        }
    }

    @Test fun skyWords() {
        assertEquals("เมฆมาก", skyText(3))
        assertEquals("ฝนฟ้าคะนอง", skyText(95))
        assertNull(skyText(1000))
    }

    @Test fun dustSteps() {
        assertEquals(listOf(0, 0, 1, 2, 3, 4), listOf(0.0, 15.0, 25.0, 37.5, 75.0, 75.1).map { pmStep(it) })
    }

    @Test fun compassTurnsTheShortWay() {
        assertEquals(20f, shortTurn(350f, 10f), 0.001f)
        assertEquals(-20f, shortTurn(10f, 350f), 0.001f)
        assertEquals("after many turns", 20f, shortTurn(-730f, 10f), 0.001f)
    }

    @Test fun shortStopIsStillDriving() {
        val stopped = Drive(gps = true, stillMs = 9_000)
        assertTrue(isDriving(false, Drive(gps = true, speedKmh = 12.0)))
        assertTrue("red light", isDriving(true, stopped))
        assertFalse("just started the engine", isDriving(false, stopped))
        assertFalse(isDriving(true, stopped.copy(stillMs = 10_000)))
        assertTrue("tunnel", isDriving(true, Drive(gps = false, speedKmh = 80.0)))
        assertFalse(isDriving(true, Drive(gps = false)))
    }

    @Test fun releaseNeedsVersionSizeAndSum() {
        val sum = "0a".repeat(32)
        assertEquals(Release(135, 9000, sum), parseRelease("""{"version": 135, "size": 9000, "sha256": "$sum"}"""))
        assertNull(parseRelease("""{"version": 135, "size": 9000, "sha256": "0a"}"""))
        assertNull(parseRelease("""{"version": 135, "size": 0, "sha256": "$sum"}"""))
        assertNull("a sign-in page of some Wi-Fi", parseRelease("<html>"))
    }

    @Test fun carRacesFromLeftToRight() {
        val way = (0..2050 step 50).map { raceAt(it.toFloat()) }
        assertTrue("never backwards", way.zipWithNext().all { (a, b) -> b > a })
        // On the screen the middle of the car is at 1.9 * way - 0.45 widths, and the car is 0.62 wide
        assertTrue("comes in from outside", way.first() * 1.9f - 0.45f < -0.31f)
        assertTrue("leaves the screen", way.last() * 1.9f - 0.45f > 1.31f)
        assertEquals("no fire before the car is there", 0f, fire(300f), 0f)
        assertEquals("full fire as it leaves", 1f, fire(1500f), 0f)
    }
}
