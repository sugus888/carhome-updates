package app.carhome

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ReportTest {
    @Test fun privateThingsAreTakenOut() {
        val out = scrub("""
            12-29 23:03:50 [2] GpsLocation.start | Last known location:  Location[gps 14.414088,101.372077 hAcc=5.0 alt=20.0]
            moved to 14.41408, 101.37207 lat=14.4140 lon: 101.3720
            Credentials updated. SSID=DIRECT-DW-some phone, IP=192.168.49.1, BSSID=06:15:CC:00:00:00, identity stable=yes
            listening (wifi=10.0.0.1, ssid='My Home', wpa=secret123)
            passphrase: hunter22 group DIRECT-BV-Somebody up
            address fe80::415:ccff:fe00:1%p2p0 of radio [Tbox of Somchai]
            poked Somchai's S24 again, plate 9กข 1234
        """.trimIndent(), listOf("Somchai's S24", "9กข 1234", ""))
        listOf("14.4", "101.3", "some phone", "06:15", "My Home", "secret", "hunter", "Somebody", "415:ccff", "Somchai", "1234").forEach {
            assertFalse("$it in $out", it in out)
        }
        assertTrue(out, "IP=192.168.49.1" in out && "identity stable=yes" in out && out.startsWith("12-29 23:03:50"))
    }

    @Test fun zerosLeftByAPowerCutGo() = assertEquals("one\n\ttwo\n", scrub("one\n\u0000\u0000\ttwo\r\n"))

    @Test fun whatTellsTheCauseStays() {
        listOf(
            "12-30 09:38:18 session ended by LINK_FAILED after 569s, reason=CONNECTION_ENDED clean=false exit=false byHand=false formed=true over=WIFI",
            "12-30 09:38:18 health heat=1 memory=312MB threads=48 link=CONNECTED",
            "12-30 09:38:18 [77] AapReadSingleMessage.doRead | AapRead: WiFi read timeout (15000ms) - connection lost.",
            "12-30 09:38:18 [77] x | Audio transport send channel=4 queue=120ms encryptWrite=80ms",
        ).forEach { assertEquals(it, scrub(it)) }
    }

    @Test fun onlyWholeLinesAreRead() {
        val f = File.createTempFile("diary", ".txt")
        try {
            f.writeText("หนึ่ง\nสอง\nsam")
            val (first, at) = readLines(f, 0, 20)!!
            assertEquals("หนึ่ง\n", first)
            assertEquals("สอง\n", readLines(f, at, 1000)!!.first)
            assertNull(readLines(f, f.length(), 1000))
            assertNull(readLines(f, f.length() + 5, 1000))
        } finally {
            f.delete()
        }
    }
}
