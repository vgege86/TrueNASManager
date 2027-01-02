package com.vgege.nasmanager

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.api.DiskStatus
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.PendingTest
import com.vgege.nasmanager.data.PendingTests
import com.vgege.nasmanager.data.Quiet
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.SmartDay
import com.vgege.nasmanager.data.SmartStore
import com.vgege.nasmanager.data.Usage
import com.vgege.nasmanager.data.UsageStore
import com.vgege.nasmanager.data.newer
import com.vgege.nasmanager.ui.bytes
import com.vgege.nasmanager.watch.Notices
import com.vgege.nasmanager.watch.PATIENCE_MILLIS
import com.vgege.nasmanager.watch.Watch
import com.vgege.nasmanager.watch.Watched
import com.vgege.nasmanager.watch.dueWeek
import com.vgege.nasmanager.watch.ended
import com.vgege.nasmanager.watch.hotDisks
import com.vgege.nasmanager.watch.look
import com.vgege.nasmanager.watch.tellWeekly
import com.vgege.nasmanager.watch.weekly
import com.vgege.nasmanager.watch.withHistory
import com.vgege.nasmanager.widget.APP
import com.vgege.nasmanager.widget.AppSummary
import com.vgege.nasmanager.widget.DiskName
import com.vgege.nasmanager.widget.PoolSummary
import com.vgege.nasmanager.widget.WidgetData
import com.vgege.nasmanager.widget.WidgetStore
import java.time.LocalDateTime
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
    fun theEndOfATestIsWaitedFor() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val tests = PendingTests(context)
        val minute = 60_000L
        val test = PendingTest("s", "sda", long = true, start = 0, minutes = 400)
        assertEquals(listOf(false, true), listOf(test.due(400 * minute), test.due(401 * minute)))
        assertEquals(listOf(false, true), listOf(test.lost(24 * 60 * minute), test.lost(7 * 24 * 60 * minute)))
        tests.add(test.copy(long = false))
        tests.add(test)
        tests.add(test.copy(server = "t"))
        assertEquals("the last one is the one that counts", listOf(test, test.copy(server = "t")), tests.all())
        tests.keepOnly(setOf("s"))
        tests.remove("s", "sdb")
        assertEquals(listOf(test), tests.all())
        tests.remove("s", "sda")
        assertTrue(tests.all().isEmpty())
        assertEquals("Prueba larga del disco sda terminada: no ha encontrado fallos.", ended(test, true))
    }

    @Test
    fun aFailedTestIsAWarning() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val smart = SmartStore(context)
        smart.add("s", "1", SmartDay(10, testFailed = true))
        val data = WidgetData(disks = listOf(DiskName("sda", "1")), at = 1)
        assertEquals(setOf("smart:sda"), data.withHistory("s", UsageStore(context), smart).warnings.keys)
        smart.add("s", "1", SmartDay(11))
        assertTrue(data.withHistory("s", UsageStore(context), smart).warnings.isEmpty())
    }

    @Test
    fun newVersions() {
        assertTrue(newer("1.5.0", "1.4.0") && newer("1.10.0", "1.9.9") && newer("2", "1.9"))
        assertFalse(newer("1.4.0", "1.4.0") || newer("1.4", "1.4.0") || newer("1.3.9", "1.4.0") || newer("1.5.0-beta", "1.4.0"))
    }

    @Test
    fun theWeeklySummary() {
        val monday = LocalDateTime.of(2027, 1, 4, 9, 30)
        assertEquals(monday.toLocalDate().toEpochDay(), dueWeek(monday))
        assertEquals("not that early", monday.toLocalDate().toEpochDay() - 7, dueWeek(monday.withHour(8)))
        assertEquals(monday.toLocalDate().toEpochDay(), dueWeek(monday.plusDays(6)))

        val gb = 1L shl 30
        val data = WidgetData(
            pools = listOf(PoolSummary("tank", true, .62f, 300 * gb, 500 * gb)), alerts = listOf("x"), at = 1, backups = 3,
            warnings = mapOf("disk:sda" to "", "backup:SNAPSHOT 1" to ""), disks = listOf(DiskName("sda", "1"), DiskName("sdb", "2")),
            apps = listOf(AppSummary("Jellyfin", "RUNNING", true), AppSummary("Otra", "RUNNING", false)),
        )
        assertEquals(
            listOf("tank: 62 % ocupado · ${tr(R.string.x_free, bytes(300 * gb))} · ${bytes(20 * gb)} más que hace una semana", "Copias: 1 con retraso", "Discos que mirar: sda", "Apps por actualizar: Jellyfin", "1 aviso pendiente"),
            weekly(data, mapOf("tank" to listOf(Usage(100, 480 * gb), Usage(106, 499 * gb))), 107).lines(),
        )

        val context = ApplicationProvider.getApplicationContext<Application>()
        val server = Server(id = "s", name = "Casa", host = "h", username = "u", apiKey = "k")
        val shown = { shadowOf(context.getSystemService(NotificationManager::class.java)).size() }
        val usage = UsageStore(context)
        tellWeekly(context, server, data, usage, monday.minusDays(2))
        assertEquals("not in the middle of a week", 0, shown())
        tellWeekly(context, server, data.copy(failure = "off"), usage, monday)
        assertEquals(0, shown())
        tellWeekly(context, server, data, usage, monday.plusDays(1))
        assertEquals("late is better than never", 1, shown())
        context.getSystemService(NotificationManager::class.java).cancelAll()
        tellWeekly(context, server, data, usage, monday.plusDays(2))
        assertEquals(0, shown())
    }

    @Test
    fun theButtonTurnsOnTheOneInUse() {
        fun server(id: String, vararg macs: String) = Server(id = id, name = id, host = "h", username = "u", apiKey = "k", macs = macs.toList())
        val mac = "00:11:22:33:44:55"
        val all = listOf(server("a"), server("b", mac), server("c", mac))
        assertEquals(listOf("c", "b", null), listOf(sleeper(AppState(all, "c")), sleeper(AppState(all, "a")), sleeper(AppState(all.take(1)))).map { it?.id })
    }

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
    fun atNightOnlyWhatIsSeriousIsTold() {
        val known = Watched().look(setOf("a"), home, 1).next
        val night = known.look(setOf("a", "b", "c"), home, 2, quiet = true, critical = setOf("c"))
        assertEquals(setOf("c"), night.fresh)
        assertEquals("the rest in the morning", setOf("b"), night.next.look(setOf("a", "b", "c"), home, 3).fresh)
        val failing = night.next.look(null, home, 1_000, quiet = true).next.look(null, home, 1_000 + PATIENCE_MILLIS, quiet = true)
        assertFalse(failing.silent)
        assertTrue(failing.next.look(null, home, 1_001 + PATIENCE_MILLIS).silent)
        assertEquals(listOf(true, true, false, false), listOf(23, 7, 8, 22).map { Quiet(23, 8).covers(it) })
        assertEquals(listOf(true, false), listOf(14, 16).map { Quiet(14, 16).covers(it) })
        assertFalse(Quiet(8, 8).covers(8))
    }

    @Test
    fun whatTheAppFindsIsToldTheFirstTime() {
        assertEquals(setOf("full:tank"), Watched().look(setOf("a", "full:tank"), home, 1).fresh)
    }

    @Test
    fun aDiskTooHotHasToCoolDown() {
        fun hot(celsius: Double?, type: String = "HDD", last: Set<String> = emptySet()) = hotDisks(listOf(DiskStatus(Disk(name = "sda", type = type), celsius)), last).values.toList()
        assertEquals(listOf("El disco sda está demasiado caliente: 56 °C"), hot(56.0))
        assertEquals(emptyList<String>(), hot(54.0))
        assertEquals(1, hot(54.0, last = setOf("disk:sda")).size)
        assertEquals(emptyList<String>(), hot(51.0, last = setOf("disk:sda")))
        assertEquals(emptyList<String>(), hot(70.0, "SSD"))
        assertEquals(emptyList<String>(), hot(null))
    }

    @Test
    fun whatHasBeenWrittenDownCounts() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val (usage, smart) = UsageStore(context) to SmartStore(context)
        val today = UsageStore.today()
        (0L..20).forEach { usage.add("w", mapOf("tank" to 1_000 + it * 10), day = today - 20 + it) }
        smart.add("w", "WD-1", SmartDay(today - 5, pending = 0))
        smart.add("w", "WD-1", SmartDay(today, pending = 2))
        val data = WidgetData(pools = listOf(PoolSummary("tank", true, null, 200, 1_200)), disks = listOf(DiskName("sda", "WD-1")), warnings = mapOf("a" to "Otra"))
        val found = data.withHistory("w", usage, smart).warnings
        assertEquals(setOf("a", "full:tank", "smart:sda"), found.keys)
        assertEquals("A este ritmo, tank se llenará en 20 días", found["full:tank"])
        assertEquals("El disco sda va a peor: sectores que no puede leer +2", found["smart:sda"])
        val roomy = data.copy(pools = listOf(PoolSummary("tank", true, null, 9_000, 1_200)), warnings = found)
        assertEquals("it is over", setOf("a", "smart:sda"), roomy.withHistory("w", usage, smart).warnings.keys)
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
