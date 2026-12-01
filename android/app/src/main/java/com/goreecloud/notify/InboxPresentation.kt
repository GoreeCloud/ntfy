package com.goreecloud.notify

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal object InboxPresentation {
    fun day(value: String, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone), locale: Locale = Locale.getDefault()): String =
        runCatching {
            val date = Instant.parse(value).atZone(zone).toLocalDate()
            when (date) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
            }
        }.getOrDefault("Unknown date")

    fun time(value: String, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        runCatching { Instant.parse(value).atZone(zone).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)) }.getOrDefault("")

    fun fullTime(value: String, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        runCatching { Instant.parse(value).atZone(zone).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)) }.getOrDefault(value)

    fun initials(topic: String): String = topic.split('-', '_').filter { it.isNotBlank() }
        .take(2).joinToString("") { it.first().uppercaseChar().toString() }.ifBlank { "#" }

    fun priority(value: Int): String = when (value) {
        1 -> "Minimum"; 2 -> "Low"; 4 -> "High"; 5 -> "Urgent"; else -> "Normal"
    }
}
