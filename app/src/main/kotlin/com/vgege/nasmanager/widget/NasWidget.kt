package com.vgege.nasmanager.widget

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
import com.vgege.nasmanager.App
import com.vgege.nasmanager.MainActivity
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.ui.bytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The state of a NAS on the home screen, brought up to date every quarter of an hour, the least Android allows. */
class NasWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH) refresh(context, asked = true) else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { draw(context, manager, it) }
        schedule(context)
        refresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context, manager, id)

    override fun onDeleted(context: Context, ids: IntArray) {
        val store = WidgetStore(context)
        ids.forEach(store::forget)
        store.keepOnly(ids(context).toList().mapNotNull(store::server).toSet())
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(JobScheduler::class.java).run {
            cancel(PERIODIC)
            cancel(NOW)
        }
    }

    companion object {
        private const val REFRESH = "com.vgege.nasmanager.widget.REFRESH"
        private const val PERIODIC = 1
        private const val NOW = 2

        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, NasWidget::class.java))

        private fun job(context: Context, id: Int) =
            JobInfo.Builder(id, ComponentName(context, WidgetJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            // Scheduling it again would start counting afresh.
            if (scheduler.getPendingJob(PERIODIC) == null) scheduler.schedule(job(context, PERIODIC).setPeriodic(JobInfo.getMinPeriodMillis()).build())
        }

        /** @param asked by the user, who has to see that something is happening. */
        fun refresh(context: Context, asked: Boolean = false) {
            if (asked) drawAll(context, "Actualizando…")
            val job = job(context, NOW)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) job.setExpedited(true) else job.setOverrideDeadline(1_000)
            context.getSystemService(JobScheduler::class.java).schedule(job.build())
        }

        fun drawAll(context: Context, note: String? = null) {
            val manager = AppWidgetManager.getInstance(context)
            ids(context).forEach { draw(context, manager, it, note) }
        }

        fun draw(context: Context, manager: AppWidgetManager, id: Int, note: String? = null) {
            val store = WidgetStore(context)
            val server = (context.applicationContext as App).store.state.value.servers.find { it.id == store.server(id) }
            manager.updateAppWidget(id, views(context, id, server, server?.let { store.data(it.id) }, height(context, manager.getAppWidgetOptions(id)), note))
        }

        /** The room there is, in dp. */
        fun height(context: Context, options: Bundle): Int {
            // The least of them is that of the phone on its side.
            val upright = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            return options.getInt(if (upright) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        }

        private val POOLS = listOf(
            Triple(R.id.pool1, R.id.pool1_text, R.id.pool1_bar), Triple(R.id.pool2, R.id.pool2_text, R.id.pool2_bar),
            Triple(R.id.pool3, R.id.pool3_text, R.id.pool3_bar),
        )

        /** @param height in dp, or 0 when not known. */
        fun views(context: Context, id: Int, server: Server?, data: WidgetData?, height: Int, note: String? = null) =
            RemoteViews(context.packageName, R.layout.widget).apply {
                setTextViewText(R.id.name, server?.name ?: context.getString(R.string.app_name))
                val (text, color) = when {
                    server == null -> "Toca para elegir un NAS" to R.color.widget_dim
                    data == null || data.at == 0L -> (data?.failure ?: "Esperando datos…") to R.color.widget_dim
                    data.pools.any { !it.healthy } -> "Un pool necesita atención" to R.color.widget_bad
                    data.alerts.size == 1 -> data.alerts.single() to R.color.widget_warning
                    data.alerts.isNotEmpty() -> "${data.alerts.size} alertas" to R.color.widget_warning
                    else -> "Todo bien" to R.color.widget_good
                }
                setTextViewText(R.id.status, text)
                setTextColor(R.id.status, context.getColor(color))

                // As many as fit, the fullest first.
                val room = if (height == 0) 1 else ((height - 96) / 36).coerceIn(0, POOLS.size)
                val pools = data?.pools.orEmpty().sortedByDescending { it.used ?: 0f }.take(room)
                POOLS.forEachIndexed { index, (row, label, bar) ->
                    val pool = pools.getOrNull(index)
                    setViewVisibility(row, if (pool == null) View.GONE else View.VISIBLE)
                    if (pool == null) return@forEachIndexed
                    val percent = pool.used?.let { (it * 100).toInt() }
                    setTextViewText(label, listOfNotNull(pool.name, percent?.let { "$it %" }, pool.free?.let { "${bytes(it)} libres" }).joinToString(" · "))
                    setProgressBar(bar, 100, percent ?: 0, false)
                }

                val known = data?.at?.takeIf { it > 0 }?.let { at ->
                    // An old datum must not pass for one of today.
                    val flags = if (DateUtils.isToday(at)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
                    val time = DateUtils.formatDateTime(context, at, flags)
                    if (data.failure != null) "Sin conexión · datos de $time" else "Actualizado: $time"
                }
                setTextViewText(R.id.time, note ?: known.orEmpty())

                val open = if (server == null) {
                    Intent(context, WidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                } else {
                    Intent(context, MainActivity::class.java).putExtra(MainActivity.SERVER, server.id)
                }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                setOnClickPendingIntent(R.id.widget, PendingIntent.getActivity(context, id, open, flags))
                val refresh = Intent(context, NasWidget::class.java).setAction(REFRESH)
                setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(context, 0, refresh, flags))
            }
    }
}

/** Brings every widget up to date. */
class WidgetJob : JobService() {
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

    private suspend fun update() = coroutineScope {
        val store = WidgetStore(this@WidgetJob)
        val wanted = NasWidget.ids(this@WidgetJob).toList().mapNotNull(store::server).toSet()
        (application as App).store.state.value.servers.filter { it.id in wanted }
            .map { server -> async { store.setData(server.id, summary(server, store.data(server.id))) } }.awaitAll()
        NasWidget.drawAll(this@WidgetJob)
    }
}
