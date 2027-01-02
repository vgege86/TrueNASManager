package com.vgege.nasmanager.ui

import android.content.Context
import android.text.format.DateFormat as AndroidDateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vgege.nasmanager.R
import com.vgege.nasmanager.Texts
import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.trn
import java.text.DateFormat
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date

private val UNITS = listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB")

fun bytes(value: Number): String {
    var amount = value.toDouble()
    var unit = 0
    while (amount >= 1024 && unit < UNITS.lastIndex) {
        amount /= 1024
        unit++
    }
    val format = if (unit == 0 || amount >= 100) "%.0f %s" else "%.1f %s"
    return format.format(Texts.locale, amount, UNITS[unit])
}

private val ACCENTS = Regex("\\p{Mn}+")

private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

/** Whether each word is in some of the [texts], whichever its case and accents. */
fun matches(words: String, vararg texts: String): Boolean {
    val all = texts.joinToString("\n", transform = ::plain)
    return plain(words).split(' ').all { it in all }
}

fun duration(seconds: Long): String {
    val days = seconds / 86_400
    val hours = seconds / 3_600 % 24
    val minutes = seconds / 60 % 60
    return when {
        days > 0 -> "$days d $hours h"
        hours > 0 -> "$hours h $minutes min"
        else -> "$minutes min"
    }
}

/** Whether the user prefers them that way. */
var fahrenheit by mutableStateOf(false)

/** Every temperature arrives in degrees Celsius. */
fun temperature(celsius: Double): String =
    if (fahrenheit) "%.0f °F".format(Texts.locale, celsius * 9 / 5 + 32) else "%.0f °C".format(Texts.locale, celsius)

fun date(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Texts.locale).format(Date(millis))

fun day(millis: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM, Texts.locale).format(Date(millis))

/** Only the day, the time or both, as short as they can be. */
fun shortDate(context: Context, millis: Long, day: Boolean, time: Boolean): String {
    val fields = (if (day) "dMMM" else "") + if (!time) "" else if (AndroidDateFormat.is24HourFormat(context)) "Hmm" else "hmma"
    return SimpleDateFormat(AndroidDateFormat.getBestDateTimePattern(Texts.locale, fields), Texts.locale).format(Date(millis))
}

/** Alerts arrive as HTML fragments. */
fun plainText(html: String): String =
    if ('<' in html || '&' in html) {
        android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim()
    } else {
        html
    }

private fun day(name: String) = when (name) {
    "mon", "1" -> tr(R.string.mondays)
    "tue", "2" -> tr(R.string.tuesdays)
    "wed", "3" -> tr(R.string.wednesdays)
    "thu", "4" -> tr(R.string.thursdays)
    "fri", "5" -> tr(R.string.fridays)
    "sat", "6" -> tr(R.string.saturdays)
    "sun", "0", "7" -> tr(R.string.sundays)
    else -> null
}

/** The usual schedules in words, and the rest as cron writes them. */
fun schedule(it: Schedule): String {
    val raw = "cron: ${it.minute} ${it.hour} ${it.dom} ${it.month} ${it.dow}"
    if (it.month != "*") return raw
    val minute = it.minute.toIntOrNull()
    val hour = it.hour.toIntOrNull()
    val everyDay = it.dom == "*" && it.dow == "*"
    if (minute == null) {
        val step = it.minute.removePrefix("*/").toIntOrNull()
        return if (step != null && it.hour == "*" && everyDay) trn(R.plurals.every_minutes, step, step) else raw
    }
    if (hour == null) {
        val step = it.hour.removePrefix("*/").toIntOrNull()
        return when {
            !everyDay -> raw
            it.hour == "*" -> tr(R.string.every_hour_cada_hora)
            step != null -> trn(R.plurals.every_hours, step, step)
            else -> raw
        }
    }
    val time = tr(R.string.at_time, "%d:%02d".format(hour, minute))
    val days = it.dow.lowercase().split(',').map(::day)
    return when {
        everyDay -> tr(R.string.every_day_x, time)
        it.dow == "*" && it.dom.toIntOrNull() != null -> tr(R.string.on_day_x_of_every_month, it.dom, time)
        it.dom == "*" && null !in days -> tr(R.string.x_x, days.joinToString(), time)
        else -> raw
    }
}

fun retention(it: Retention): String {
    val unit = when (it.unit) {
        "HOUR" -> R.plurals.hours
        "DAY" -> R.plurals.days
        "WEEK" -> R.plurals.weeks
        "MONTH" -> R.plurals.months
        "YEAR" -> R.plurals.years
        else -> return "${it.value} ${it.unit}"
    }
    return trn(unit, it.value, it.value)
}
