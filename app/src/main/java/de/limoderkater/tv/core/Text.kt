package de.limoderkater.tv.core

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MARKS = Regex("\\p{Mn}+")

/** Vereinheitlicht Text für die Suche: „ZDF Köln" und „zdf koln" treffen denselben Eintrag. */
fun String.searchKey(): String {
    val lower = lowercase(Locale.GERMAN).replace("ß", "ss")
    // Reine ASCII-Namen sind der Normalfall; die teure Normalisierung entfällt dann.
    if (lower.all { it.code < 128 }) return lower.trim()
    return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(MARKS, "").trim()
}

object Zeit {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val uhr = DateTimeFormatter.ofPattern("HH:mm", Locale.GERMAN)
    private val tag = DateTimeFormatter.ofPattern("EEE, d. MMM", Locale.GERMAN)
    private val jahr = DateTimeFormatter.ofPattern("d. MMM yyyy", Locale.GERMAN)
    private val voll = DateTimeFormatter.ofPattern("d. MMM yyyy, HH:mm", Locale.GERMAN)

    fun uhrzeit(ms: Long): String = uhr.format(Instant.ofEpochMilli(ms).atZone(zone))
    fun datum(ms: Long): String = tag.format(Instant.ofEpochMilli(ms).atZone(zone))
    fun datumJahr(ms: Long): String = jahr.format(Instant.ofEpochMilli(ms).atZone(zone))
    fun datumUhrzeit(ms: Long): String = voll.format(Instant.ofEpochMilli(ms).atZone(zone))
    fun tag(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** 3.725.000 ms → „1:02:05". */
    fun dauer(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = total % 3600 / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.GERMAN, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.GERMAN, "%d:%02d", m, s)
    }
}

/** Dateigröße in lesbarer Form mit deutschem Dezimalkomma. */
fun Long.alsGroesse(): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return if (unit < 2) "${value.toLong()} ${units[unit]}" else String.format(Locale.GERMAN, "%.1f %s", value, units[unit])
}
