package com.vaeryn.echomem.core.util

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale

object Date {
    fun format(d: Date): String {
        // convert java.util.Date → ZonedDateTime in the user's local timezone
        val zoned = d.toInstant()
            .atZone(ZoneId.systemDefault())

        // format it however you like
        val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withLocale(Locale.getDefault())

        return formatter.format(zoned)
    }

    fun format(d: LocalDate): String {
        // format it however you like
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
            .withLocale(Locale.getDefault())

        return formatter.format(d)
    }
}