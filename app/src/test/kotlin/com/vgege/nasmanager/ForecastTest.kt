package com.vgege.nasmanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vgege.nasmanager.data.Forecast
import com.vgege.nasmanager.data.Routes
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.SmartDay
import com.vgege.nasmanager.data.SmartStore
import com.vgege.nasmanager.data.Usage
import com.vgege.nasmanager.data.UsageStore
import com.vgege.nasmanager.data.by
import com.vgege.nasmanager.data.forecast
import com.vgege.nasmanager.data.growth
import com.vgege.nasmanager.watch.describe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class ForecastTest {
    private fun growing(days: Int, by: Long, from: Long = 1_000) = (0 until days).map { Usage(100L + it, from + it * by) }

    @Test
    fun itTakesAWeekToKnow() {
        assertEquals(Forecast.Learning(7), forecast(emptyList(), 1_000, 100))
        assertEquals(Forecast.Learning(4), forecast(growing(4, 10), 1_000, 103))
        assertTrue(forecast(growing(8, 10), 1_000, 107) is Forecast.Full)
        // Two looks far apart are not a trend.
        assertEquals(Forecast.Learning(1), forecast(listOf(Usage(100, 1), Usage(120, 9)), 1_000, 120))
    }

    @Test
    fun whenItWillBeFull() {
        assertEquals(Forecast.Full(100, 70), forecast(growing(20, 10), 1_000, 119))
        assertEquals(Forecast.Steady, forecast(growing(20, 0), 1_000, 119))
        assertEquals(Forecast.Steady, forecast(growing(20, -5), 1_000, 119))
        assertEquals("in centuries", Forecast.Steady, forecast(growing(20, 1), 1_000_000, 119))
        // What happened months ago no longer counts.
        assertEquals(Forecast.Steady, forecast(listOf(Usage(1, 0)) + growing(20, 0), 1_000, 119))
    }

    @Test
    fun oneADayIsKept() {
        val store = UsageStore(ApplicationProvider.getApplicationContext<Context>())
        store.add("a", mapOf("tank" to 5), day = 1)
        store.add("a", mapOf("tank" to 6), day = 1)
        assertEquals(listOf(Usage(1, 6), Usage(2, 7)), store.add("a", mapOf("tank" to 7), day = 2)["tank"])
        assertEquals("one that is away is not forgotten", 2, store.add("a", mapOf("usb" to 1), day = 3)["tank"]!!.size)
        (3L..200).forEach { store.add("a", mapOf("tank" to it), day = it) }
        assertEquals(90, store.of("a")["tank"]!!.size)
        store.keepOnly(setOf("b"))
        assertTrue(store.of("a").isEmpty())
    }

    @Test
    fun aDiskIsComparedWithItself() {
        val store = SmartStore(ApplicationProvider.getApplicationContext<Context>())
        store.add("a", "WD-1", SmartDay(100, 5, 0, 0, null))
        assertNull("nothing to compare with", growth(store.of("a").getValue("WD-1")))
        store.add("a", "WD-1", SmartDay(110, 5, 0, 0, 2))
        assertEquals(false, growth(store.of("a").getValue("WD-1"))!!.worse)
        store.add("a", "WD-1", SmartDay(120, 8, 0, 0, 2))
        val worse = growth(store.of("a").getValue("WD-1"))!!
        assertEquals(listOf(100L, 3L, 0L), listOf(worse.since, worse.reallocated, worse.cableErrors))
        assertEquals("Sectores dañados ya sustituidos +3".lowercase(), describe(worse).lowercase())
        // What was wrong long ago, and has not gone further, is no news.
        store.add("a", "WD-1", SmartDay(145, 8, 0, 0, 2))
        assertEquals(false, growth(store.of("a").getValue("WD-1").filter { it.day >= 120 })!!.worse)
        store.add("a", "", SmartDay(1))
        assertEquals(setOf("WD-1"), store.of("a").keys)
        assertTrue(store.claim("a", 145))
        assertEquals("once a day", false, store.claim("a", 145))
        store.keepOnly(setOf("b"))
        assertTrue(store.of("a").isEmpty())
        assertTrue(store.claim("a", 145))
    }

    @Test
    fun appsOpenAtTheAddressThatWorks() {
        val server = Server(id = "r", name = "Casa", host = "192.168.1.5", username = "u", apiKey = "k", certificateSha256 = "AA", otherHost = "nas.ts.net", otherPort = 8443)
        assertEquals("http://192.168.1.5:8096/web?a=1", Routes.url(server, "http://192.168.1.5:8096/web?a=1"))
        Routes.reached(server, 1)
        assertEquals("http://nas.ts.net:8096/web?a=1", Routes.url(server, "http://192.168.1.5:8096/web?a=1"))
        assertEquals("one with a name of its own stays", "https://fotos.casa/", Routes.url(server, "https://fotos.casa/"))
        assertEquals(Triple("nas.ts.net", 8443, "AA"), Routes.of(server).run { Triple(host, port, certificateSha256) })
        assertEquals("BB", server.copy(otherCertificateSha256 = "BB").by(1).certificateSha256)
        // Taken away later, only the first is left.
        assertEquals("192.168.1.5", Routes.of(server.copy(otherHost = "")).host)
        Routes.reached(server, 0)
        assertEquals("192.168.1.5", Routes.of(server).host)
    }
}
