package com.vgege.nasmanager.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.net.toUri
import com.vgege.nasmanager.App
import com.vgege.nasmanager.MainActivity
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.ssh.HostKeyException
import com.vgege.nasmanager.core.ssh.readSmart
import com.vgege.nasmanager.data.PendingTest
import com.vgege.nasmanager.data.PendingTests
import com.vgege.nasmanager.data.Routes
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.SmartDay
import com.vgege.nasmanager.data.SmartStore
import com.vgege.nasmanager.data.UsageStore
import com.vgege.nasmanager.ssh.auth
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.ui.Opening
import com.vgege.nasmanager.widget.APP
import com.vgege.nasmanager.widget.AppsWidget
import com.vgege.nasmanager.widget.DiskName
import com.vgege.nasmanager.widget.NasWidget
import com.vgege.nasmanager.widget.WidgetData
import com.vgege.nasmanager.widget.WidgetStore
import com.vgege.nasmanager.widget.summary
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** Looks at each NAS with a widget, or with notifications on, every quarter of an hour, the least Android allows. */
object Watch {
    private const val NOW = 2
    private const val PERIODIC = 3

    /** Up to 0.4, and it did not outlive a restart of the phone. */
    private const val OLD_PERIODIC = 1

    private fun job(context: Context, id: Int) =
        JobInfo.Builder(id, ComponentName(context, WatchJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)

    /** Those to look at. */
    fun servers(context: Context): List<Server> {
        val store = WidgetStore(context)
        val shown = NasWidget.ids(context).toList().mapNotNull(store::server).toSet()
        val testing = PendingTests(context).all().map { it.server }.toSet()
        return (context.applicationContext as App).store.state.value.servers.filter { it.notify || it.id in shown || it.id in testing }
    }

    /** Starts or stops looking, whichever is needed. */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        scheduler.cancel(OLD_PERIODIC)
        val servers = servers(context)
        val known = (context.applicationContext as App).store.state.value.servers.map { it.id }.toSet()
        UsageStore(context).keepOnly(known)
        SmartStore(context).keepOnly(known)
        PendingTests(context).keepOnly(known)
        WidgetStore(context).keepOnly(servers.map { it.id }.toSet())
        if (servers.isEmpty()) {
            scheduler.cancel(PERIODIC)
            scheduler.cancel(NOW)
        } else if (scheduler.getPendingJob(PERIODIC) == null) {
            // Scheduling it again would start counting afresh.
            scheduler.schedule(job(context, PERIODIC).setPeriodic(JobInfo.getMinPeriodMillis()).setPersisted(true).build())
        }
    }

    fun now(context: Context) {
        val job = job(context, NOW)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) job.setExpedited(true) else job.setOverrideDeadline(1_000)
        context.getSystemService(JobScheduler::class.java).schedule(job.build())
    }

    /** Tells one network from another as well as can be done without asking for the location. */
    fun network(context: Context): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: return null
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return null
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> {
                val routes = connectivity.getLinkProperties(network)?.routes.orEmpty()
                "local " + routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }.sorted().joinToString()
            }
        }
    }

    /** Remembers how a look went and tells the user what is new. */
    fun report(context: Context, server: Server, data: WidgetData, now: Long, quiet: Boolean = false) {
        val store = WidgetStore(context)
        val before = store.watched(server.id)
        val outdated = data.apps?.takeIf { data.failure == null }?.filter { it.outdated }?.map { it.name }?.toSet()
        val verdict = before.look(data.warnings.keys.takeIf { data.failure == null }, network(context), now, quiet, data.critical)
        val newlyOutdated = server.notifyUpdates && before.newlyOutdated(outdated).isNotEmpty()
        // What has not been told yet is still news after the quiet hours.
        store.setWatched(server.id, verdict.next.copy(outdated = if (outdated == null || quiet && newlyOutdated) before.outdated else outdated))
        val notices = Notices(context, server)
        verdict.gone.forEach(notices::cancel)
        verdict.fresh.forEach { notices.show(it, data.warnings.getValue(it)) }
        if (outdated?.isEmpty() == true) notices.cancel(Notices.UPDATES)
        if (newlyOutdated && !quiet) {
            val names = outdated.orEmpty().sorted()
            notices.show(Notices.UPDATES, trn(R.plurals.apps_can_be_updated, names.size, names.size, names.joinToString()))
        }
        if (verdict.back) notices.cancel(Notices.SILENT)
        if (verdict.silent) notices.show(Notices.SILENT, tr(R.string.it_has_not_been_reachable_for, data.failure))
    }
}

/** Tells how it is doing, if it is time to. One that cannot be reached, or in the quiet hours, is told of later. */
fun tellWeekly(context: Context, server: Server, data: WidgetData, usage: UsageStore, now: LocalDateTime) {
    val store = WidgetStore(context)
    val due = dueWeek(now)
    val last = store.week(server.id)
    if (data.failure != null || last != null && last >= due) return
    store.setWeek(server.id, due)
    // Turned on in the middle of a week, it waits for the next one.
    if (last == null && now.toLocalDate().toEpochDay() != due) return
    Notices(context, server).show(Notices.WEEKLY, tr(R.string.weekly_summary) + "\n" + weekly(data, usage.of(server.id), now.toLocalDate().toEpochDay()))
}

/** @param passed null if it was interrupted. */
fun ended(test: PendingTest, passed: Boolean?): String {
    val what = tr(if (test.long) R.string.long_test else R.string.short_test)
    return tr(
        when (passed) {
            true -> R.string.x_of_x_ended_well
            false -> R.string.x_of_x_found_faults
            null -> R.string.x_of_x_was_interrupted
        },
        what, test.disk,
    )
}

/** The notifications of a NAS. */
class Notices(private val context: Context, private val server: Server) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    private fun opening(id: String) = when {
        id == SILENT || id == WEEKLY -> null
        id.startsWith(APP) -> Opening.Apps
        id.startsWith(TEST) -> Opening.Storage
        else -> Finding.of(id)?.opens ?: Opening.Alerts
    }

    private fun tag(id: String) = "${server.id} $id"

    fun cancel(id: String) = manager.cancel(tag(id), NOTICE)

    fun cancelAll() = manager.activeNotifications.filter { it.tag?.startsWith("${server.id} ") == true }.forEach { manager.cancel(it.tag, it.id) }

    fun show(id: String, text: String) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.nas_alerts), NotificationManager.IMPORTANCE_DEFAULT))
        // The address only makes each one different for Android.
        val open = Intent(context, MainActivity::class.java).setData("nas:${tag(id)}".toUri())
            .putExtra(MainActivity.SERVER, server.id).putExtra(MainActivity.OPEN, opening(id)?.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        manager.notify(
            tag(id), NOTICE,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_alerts)
                .setContentTitle(server.name)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        /** In place of the id of an alert, for not answering. */
        const val SILENT = "silent"

        /** And for the apps that can be updated. No app can be called so. */
        const val UPDATES = "$APP updates"

        /** Goes before the disk whose test has ended. */
        const val TEST = "test:"

        /** The weekly summary. */
        const val WEEKLY = "weekly"
        private const val CHANNEL = "alerts"

        /** The other one is that of the open consoles. */
        private const val NOTICE = 100
    }
}

/** Looks at every NAS that has to be, and brings the widgets up to date. */
class WatchJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        running[params.jobId] = scope.launch {
            try {
                update()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Once a day, one after another. Those asleep are left alone. */
    private suspend fun lookAtDisks(server: Server, disks: List<DiskName>, smart: SmartStore) {
        // Its identity is only accepted with the app open.
        if (!server.ssh.ready || server.ssh.hostFingerprint == null || disks.isEmpty() || !smart.claim(server.id, UsageStore.today())) return
        val now = Routes.of(server)
        for (disk in disks) {
            val report = try {
                runInterruptible { readSmart(now.host, now.ssh.port, now.ssh.username, now.ssh.auth(), now.ssh.hostFingerprint, disk.name, wake = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: HostKeyException) {
                return
            } catch (_: Exception) {
                // Asleep, or one that does not tell its health.
                continue
            }
            smart.add(server.id, disk.serial, SmartDay(UsageStore.today(), report))
        }
    }

    /** Those started from the app whose time has come. */
    private suspend fun lookAtTests(server: Server, tests: PendingTests) {
        val time = System.currentTimeMillis()
        for (test in tests.all().filter { it.server == server.id && it.due(time) }) {
            val now = Routes.of(server)
            val report = try {
                runInterruptible { readSmart(now.host, now.ssh.port, now.ssh.username, now.ssh.auth(), now.ssh.hostFingerprint, test.disk) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // It may be off. There will be other times.
                if (test.lost(time)) tests.remove(server.id, test.disk)
                continue
            }
            if (report.testing != null && !test.lost(time)) continue
            tests.remove(server.id, test.disk)
            if (report.testing == null) Notices(this, server).show(Notices.TEST + test.disk, ended(test, report.lastTest))
        }
    }

    private suspend fun update() = coroutineScope {
        val context = this@WatchJob
        val store = WidgetStore(context)
        val servers = Watch.servers(context)
        val withApps = AppsWidget.ids(context).toList().mapNotNull(store::server).toSet()
        val usage = UsageStore(context)
        val smart = SmartStore(context)
        val state = (application as App).store.state.value
        val quiet = state.quiet?.covers(LocalTime.now().hour) == true
        val tests = PendingTests(context)
        val testing = tests.all().isNotEmpty()
        servers.map { server ->
            async {
                var data = summary(server, store.data(server.id), apps = server.id in withApps)
                if (data.failure == null) usage.add(server.id, data.pools.mapNotNull { pool -> pool.usedBytes?.let { pool.name to it } }.toMap())
                if (data.failure == null && server.notify && server.watchDisks) lookAtDisks(server, data.disks, smart)
                data = data.withHistory(server.id, usage, smart)
                store.setData(server.id, data)
                if (server.notify) Watch.report(context, server, data, System.currentTimeMillis(), quiet)
                if (!quiet) lookAtTests(server, tests)
                if (server.notify && state.weekly && !quiet) tellWeekly(context, server, data, usage, LocalDateTime.now())
            }
        }.awaitAll()
        NasWidget.drawAll(context)
        // It may have been the only reason to look.
        if (testing && tests.all().isEmpty()) Watch.schedule(context)
    }
}
