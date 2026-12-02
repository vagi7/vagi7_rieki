package com.vagi7.rieki.ui

import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val numberFormat: NumberFormat = NumberFormat.getNumberInstance(Locale.JAPAN)

fun yen(value: Int?): String = value?.let { "¥" + numberFormat.format(it.toLong()) } ?: "—"

fun signedYen(value: Int?): String = when {
    value == null -> "—"
    value > 0 -> "+¥" + numberFormat.format(value.toLong())
    value < 0 -> "-¥" + numberFormat.format((-value).toLong())
    else -> "¥0"
}

fun percent(value: Double?): String =
    value?.let { String.format(Locale.JAPAN, "%+.2f%%", it) } ?: "—"

fun japaneseDate(isoDate: String): String = try {
    LocalDate.parse(isoDate).format(DateTimeFormatter.ofPattern("M月d日(E)", Locale.JAPAN))
} catch (e: Exception) {
    isoDate
}

fun clockTime(isoDateTime: String): String = try {
    OffsetDateTime.parse(isoDateTime).format(DateTimeFormatter.ofPattern("HH:mm", Locale.JAPAN))
} catch (e: Exception) {
    ""
}

fun updatedAtText(epochMillis: Long): String = try {
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("M/d HH:mm", Locale.JAPAN))
} catch (e: Exception) {
    ""
}

fun normalizeUrl(raw: String): String {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> ""
        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
        else -> "https://$trimmed"
    }
}
