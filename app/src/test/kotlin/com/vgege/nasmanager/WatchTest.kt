package com.vgege.nasmanager

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.watch.Notices
import com.vgege.nasmanager.watch.PATIENCE_MILLIS
import com.vgege.nasmanager.watch.Watch
import com.vgege.nasmanager.watch.Watched
import com.vgege.nasmanager.watch.look
import com.vgege.nasmanager.widget.APP
import com.vgege.nasmanager.widget.AppSummary
import com.vgege.nasmanager.widget.WidgetData
import com.vgege.nasmanager.widget.WidgetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class WatchTest {
    private val home = "local 192.168.1.1"

    @Test
    fun onlyNewAlertsAreTold() {
        val first = Watched().look(setOf("a"), home, 1)
        assertTrue("those there already were are not news", first.fresh.isEmpty())
        val second = first.next.look(setOf("a", "b"), home, 2)
        assertEquals(setOf("b"), second.fresh)
        val third = second.next.look(setOf("b"), home, 3)
        assertTrue(third.fresh.isEmpty())
        assertEquals(setOf("a"), third.gone)
        assertEquals("one that comes back is new", setOf("a"), third.next.look(setOf("a", "b"), home, 4).fresh)
    }

    @Test
    fun silenceIsToldOnceAndOnlyFromTheSameNetwork() {
        val known = Watched().look(setOf("a"), home, 0).next
        val away = known.look(null, "cellular", 1).next.look(null, "cellular", PATIENCE_MILLIS * 5)
        assertFalse(away.silent)

        val failing = away.next.look(null, home, 1_000)
        assertFalse("it may be a restart", failing.silent)
        assertFalse(failing.next.look(null, home, 2_000).silent)
        val late = failing.next.look(null, home, 1_000 + PATIENCE_MILLIS)
        assertTrue(late.silent)
        assertFalse(late.next.look(null, home, 1_000 + PATIENCE_MILLIS * 9).silent)

        val back = late.next.look(setOf("a", "b"), home, 1_000 + PATIENCE_MILLIS * 10)
        assertTrue(back.back)
        assertEquals("what happened meanwhile is told", setOf("b"), back.fresh)
        assertFalse(back.next.told)
    }

    @Test
    fun aNasNeverReachedIsNotMissed() {
        val never = Watched().look(null, home, 1)
        assertFalse(never.next.look(null, home, PATIENCE_MILLIS * 3).silent)
    }

    @Test
    fun anAppThatStopsByItselfIsToldAndOpensTheApps() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        val server = Server(id = "2", name = "Casa", host = "nas", username = "u", apiKey = "k", notify = true)
        Watch.report(context, server, WidgetData(), 1)
        Watch.report(context, server, WidgetData(warnings = mapOf("${APP}jellyfin" to "Jellyfin se ha parado por un error")), 2)
        val notice = manager.activeNotifications.single().notification
        assertEquals("Jellyfin se ha parado por un error", notice.extras.getCharSequence("android.text").toString())
        assertEquals("Apps", shadowOf(notice.contentIntent).savedIntent.getStringExtra(MainActivity.OPEN))
    }

    @Test
    fun appsToUpdateAreToldOnceAndTogether() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        val server = Server(id = "9", name = "Casa", host = "nas", username = "u", apiKey = "k", notify = true)
        fun look(server: Server, vararg outdated: String) =
            Watch.report(context, server, WidgetData(apps = listOf("Plex", "Immich").map { AppSummary(it, "RUNNING", it in outdated) }), 1)
        look(server, "Plex")
        assertTrue("those there already were are not news", manager.activeNotifications.isEmpty())
        look(server, "Plex", "Immich")
        assertEquals("Se pueden actualizar 2 apps: Immich, Plex", manager.activeNotifications.single().notification.extras.getCharSequence("android.text").toString())
        Watch.report(context, server, WidgetData(failure = "nada"), 2)
        manager.cancelAll()
        look(server, "Plex", "Immich")
        assertTrue("once is enough", manager.activeNotifications.isEmpty())
        look(server)
        look(server.copy(notifyUpdates = false), "Plex")
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test
    fun notificationsComeAndGo() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val manager = context.getSystemService(NotificationManager::class.java)
        val server = Server(id = "1", name = "Casa", host = "nas", username = "u", apiKey = "k", notify = true)
        fun texts() = manager.activeNotifications.map { it.notification.extras.getCharSequence("android.text").toString() }.sorted()

        Watch.report(context, server, WidgetData(warnings = mapOf("a" to "Vieja")), 1)
        assertEquals(emptyList<String>(), texts())
        Watch.report(context, server, WidgetData(warnings = mapOf("a" to "Vieja", "b" to "Disco caliente", "c" to "Pool degradado")), 2)
        assertEquals(listOf("Disco caliente", "Pool degradado"), texts())
        Watch.report(context, server, WidgetData(warnings = mapOf("c" to "Pool degradado")), 3)
        assertEquals(listOf("Pool degradado"), texts())
        assertEquals(setOf("c"), WidgetStore(context).watched("1").seen)
        Notices(context, server.copy(id = "11")).show("x", "De otro")
        Notices(context, server).cancelAll()
        assertEquals(listOf("De otro"), texts())
    }
}
