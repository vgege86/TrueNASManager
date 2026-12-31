package com.vgege.nasmanager.ui

import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val UNITS = listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB")

fun bytes(value: Number): String {
    var amount = value.toDouble()
    var unit = 0
    while (amount >= 1024 && unit < UNITS.lastIndex) {
        amount /= 1024
        unit++
    }
    val format = if (unit == 0 || amount >= 100) "%.0f %s" else "%.1f %s"
    return format.format(Locale.getDefault(), amount, UNITS[unit])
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

fun date(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

/** Alerts arrive as HTML fragments. */
fun plainText(html: String): String =
    if ('<' in html || '&' in html) {
        android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim()
    } else {
        html
    }

private val DAYS = mapOf(
    "mon" to "lunes", "tue" to "martes", "wed" to "miércoles", "thu" to "jueves", "fri" to "viernes", "sat" to "sábados", "sun" to "domingos",
    "1" to "lunes", "2" to "martes", "3" to "miércoles", "4" to "jueves", "5" to "viernes", "6" to "sábados", "0" to "domingos", "7" to "domingos",
)

/** The usual schedules in words, and the rest as cron writes them. */
fun schedule(it: Schedule): String {
    val raw = "cron: ${it.minute} ${it.hour} ${it.dom} ${it.month} ${it.dow}"
    if (it.month != "*") return raw
    val minute = it.minute.toIntOrNull()
    val hour = it.hour.toIntOrNull()
    val everyDay = it.dom == "*" && it.dow == "*"
    if (minute == null) {
        val step = it.minute.removePrefix("*/").toIntOrNull()
        return if (step != null && it.hour == "*" && everyDay) "cada $step minutos" else raw
    }
    if (hour == null) {
        val step = it.hour.removePrefix("*/").toIntOrNull()
        return when {
            !everyDay -> raw
            it.hour == "*" -> "cada hora"
            step != null -> "cada $step horas"
            else -> raw
        }
    }
    val time = "a las %d:%02d".format(hour, minute)
    val days = it.dow.lowercase().split(',').map(DAYS::get)
    return when {
        everyDay -> "cada día $time"
        it.dow == "*" && it.dom.toIntOrNull() != null -> "el día ${it.dom} de cada mes $time"
        it.dom == "*" && null !in days -> "los ${days.joinToString()} $time"
        else -> raw
    }
}

fun retention(it: Retention): String {
    val (one, many) = when (it.unit) {
        "HOUR" -> "hora" to "horas"
        "DAY" -> "día" to "días"
        "WEEK" -> "semana" to "semanas"
        "MONTH" -> "mes" to "meses"
        "YEAR" -> "año" to "años"
        else -> it.unit to it.unit
    }
    return "${it.value} ${if (it.value == 1) one else many}"
}
