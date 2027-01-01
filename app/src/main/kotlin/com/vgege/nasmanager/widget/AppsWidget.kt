package com.vgege.nasmanager.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import com.vgege.nasmanager.ui.Opening

/** The apps of a NAS on the home screen: which ones run, and which can be updated. */
class AppsWidget : NasWidget() {
    companion object {
        fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, AppsWidget::class.java))

        private val AppSummary.rank
            get() = when {
                state == "CRASHED" -> 0
                state != "RUNNING" && state != "STOPPED" -> 1
                outdated -> 2
                state == "RUNNING" -> 3
                else -> 4
            }

        /** @param height in dp, or 0 when not known. */
        fun views(context: Context, id: Int, server: Server?, data: WidgetData?, height: Int, note: String? = null) =
            RemoteViews(context.packageName, R.layout.widget_apps).apply {
                setTextViewText(R.id.name, server?.name ?: context.getString(R.string.app_name))
                val apps = data?.apps
                val crashed = apps.orEmpty().count { it.state == "CRASHED" }
                val outdated = apps.orEmpty().count { it.outdated }
                val running = apps.orEmpty().count { it.state == "RUNNING" }
                val (text, color) = when {
                    server == null -> tr(R.string.tap_to_choose_a_nas) to R.color.widget_dim
                    data == null || data.at == 0L -> (data?.failure ?: tr(R.string.waiting_for_data)) to R.color.widget_dim
                    // The NAS was known from the other widget, and is being asked for them.
                    apps == null && note != null -> tr(R.string.waiting_for_data) to R.color.widget_dim
                    apps == null -> (data.failure ?: tr(R.string.the_apps_cannot_be_seen)) to R.color.widget_dim
                    apps.isEmpty() -> tr(R.string.there_are_no_apps) to R.color.widget_dim
                    crashed > 0 -> trn(R.plurals.apps_failed, crashed, crashed) to R.color.widget_bad
                    outdated > 0 -> trn(R.plurals.apps_to_update, outdated, outdated) to R.color.widget_warning
                    else -> tr(R.string.x_of_x_running, running, apps.size) to R.color.widget_good
                }
                setTextViewText(R.id.status, text)
                setTextColor(R.id.status, context.getColor(color))

                // As many as fit, first those that need something.
                val room = if (height == 0) 1 else ((height - 108) / 19).coerceIn(0, 20)
                val sorted = apps.orEmpty().sortedWith(compareBy({ it.rank }, { it.name.lowercase() }))
                val shown = if (sorted.size > room) sorted.take((room - 1).coerceAtLeast(0)) else sorted
                val lines = SpannableStringBuilder()
                for (app in shown) {
                    if (lines.isNotEmpty()) lines.append("\n")
                    val (state, tint) = when (app.state) {
                        "RUNNING" -> tr(R.string.running) to R.color.widget_good
                        "STOPPED" -> tr(R.string.stopped) to R.color.widget_dim
                        "CRASHED" -> tr(R.string.failed) to R.color.widget_bad
                        else -> tr(R.string.changing) to R.color.widget_warning
                    }
                    lines.append("●", ForegroundColorSpan(context.getColor(tint)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append(" ${app.name}")
                    // The colour alone does not say it to everyone.
                    lines.append(" · $state", ForegroundColorSpan(context.getColor(R.color.widget_dim)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (app.outdated) lines.append(" · ↑", ForegroundColorSpan(context.getColor(R.color.widget_warning)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (shown.size < sorted.size && room > 0) lines.append("\n" + tr(R.string.and_x_more, sorted.size - shown.size))
                setTextViewText(R.id.apps, lines)
                setViewVisibility(R.id.apps, if (lines.isEmpty()) View.GONE else View.VISIBLE)
                frame(context, id, server, data, note, Opening.Apps)
            }
    }
}
