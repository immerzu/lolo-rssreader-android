package de.lolo.rssreader.ui

import android.text.format.DateUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatRelativeTime(timestamp: Long?, neverLabel: String = "nie"): String {
    if (timestamp == null) {
        return neverLabel
    }

    return DateUtils.getRelativeTimeSpanString(
        timestamp,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE
    ).toString()
}

fun formatFeedUpdatedAt(timestamp: Long?): String {
    if (timestamp == null) {
        return "nie"
    }

    // Formatter wiederverwenden: die Erzeugung pro Zeile und Recomposition war beim
    // Scrollen messbar (RSS-PERF-001). ThreadLocal haelt die Instanz threadsicher.
    val formatter = feedUpdatedAtFormatter.get()
        ?: SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()).also(feedUpdatedAtFormatter::set)
    return formatter.format(Date(timestamp))
}

private val feedUpdatedAtFormatter = ThreadLocal<SimpleDateFormat>()



