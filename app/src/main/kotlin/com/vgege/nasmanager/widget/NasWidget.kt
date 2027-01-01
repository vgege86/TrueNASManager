package com.vgege.nasmanager.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
import com.vgege.nasmanager.App
import com.vgege.nasmanager.MainActivity
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.ui.Opening
import com.vgege.nasmanager.ui.bytes
import com.vgege.nasmanager.ui.shortDate
import com.vgege.nasmanager.watch.Watch

/** The state of a NAS on the home screen, brought up to date every quarter of an hour, the least Android allows. */
open class NasWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH) refresh(context, asked = true) else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { draw(context, manager, it) }
        Watch.schedule(context)
        refresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context, manager, id)

    override fun onDeleted(context: Context, ids: IntArray) {
        val store = WidgetStore(context)
        ids.forEach(store::forget)
        Watch.schedule(context)
    }

    companion object {
        private const val REFRESH = "com.vgege.nasmanager.widget.REFRESH"

        /** Of both kinds. */
        fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, NasWidget::class.java)) + AppsWidget.ids(context)

        /** @param asked by the user, who has to see that something is happening. */
        fun refresh(context: Context, asked: Boolean = false) {
            if (asked) drawAll(context, tr(R.string.updating_actualizando))
            Watch.now(context)
        }

        fun drawAll(context: Context, note: String? = null) {
            val manager = AppWidgetManager.getInstance(context)
            ids(context).forEach { draw(context, manager, it, note) }
        }

        fun draw(context: Context, manager: AppWidgetManager, id: Int, note: String? = null) {
            val store = WidgetStore(context)
            val server = (context.applicationContext as App).store.state.value.servers.find { it.id == store.server(id) }
            val data = server?.let { store.data(it.id) }
            val height = height(context, manager.getAppWidgetOptions(id))
            val ofApps = manager.getAppWidgetInfo(id)?.provider?.className == AppsWidget::class.java.name
            manager.updateAppWidget(id, if (ofApps) AppsWidget.views(context, id, server, data, height, note) else views(context, id, server, data, height, note))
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
                    server == null -> tr(R.string.tap_to_choose_a_nas) to R.color.widget_dim
                    data == null || data.at == 0L -> (data?.failure ?: tr(R.string.waiting_for_data)) to R.color.widget_dim
                    data.pools.any { !it.healthy } -> tr(R.string.a_pool_needs_attention) to R.color.widget_bad
                    data.alerts.size == 1 -> data.alerts.single() to R.color.widget_warning
                    data.alerts.isNotEmpty() -> trn(R.plurals.alerts, data.alerts.size, data.alerts.size) to R.color.widget_warning
                    else -> tr(R.string.all_good) to R.color.widget_good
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
                    setTextViewText(label, listOfNotNull(pool.name, percent?.let { "$it %" }, pool.free?.let { tr(R.string.x_free, bytes(it)) }).joinToString(" · "))
                    setProgressBar(bar, 100, percent ?: 0, false)
                }

                frame(context, id, server, data, note, null)
            }

        /** What both kinds have around. */
        fun RemoteViews.frame(context: Context, id: Int, server: Server?, data: WidgetData?, note: String?, place: Opening?) {
            val known = data?.at?.takeIf { it > 0 }?.let { at ->
                // An old datum must not pass for one of today.
                val time = shortDate(context, at, day = !DateUtils.isToday(at), time = true)
                if (data.failure != null) tr(R.string.offline_data_from_x, time) else tr(R.string.updated_x, time)
            }
            setContentDescription(R.id.refresh, tr(R.string.widget_refresh))
            setTextViewText(R.id.time, note ?: known.orEmpty())

            val open = if (server == null) {
                Intent(context, WidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            } else {
                Intent(context, MainActivity::class.java).putExtra(MainActivity.SERVER, server.id).putExtra(MainActivity.OPEN, place?.name)
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            setOnClickPendingIntent(R.id.widget, PendingIntent.getActivity(context, id, open, flags))
            val refresh = Intent(context, NasWidget::class.java).setAction(REFRESH)
            setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(context, 0, refresh, flags))
        }
    }
}
