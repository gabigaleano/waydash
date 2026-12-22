package com.recon.dash.ui

import android.content.Context
import android.text.format.DateFormat
import java.util.Date

/** The dash map's bottom pill: time left ("2h 15m") and, below, the hour of arrival on the phone's clock. */
internal fun dashEta(context: Context, seconds: Double, now: Long = System.currentTimeMillis()): Pair<String, String> {
    val minutes = (seconds / 60).toInt().coerceAtLeast(1)
    val left = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "$minutes min"
    return left to DateFormat.getTimeFormat(context).format(Date(now + (seconds * 1000).toLong()))
}
