package com.vgege.nasmanager.ui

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
