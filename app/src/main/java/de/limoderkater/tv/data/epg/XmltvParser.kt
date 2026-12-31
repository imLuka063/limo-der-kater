package de.limoderkater.tv.data.epg

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneOffset

data class XmltvProgram(val channelId: String, val start: Long, val end: Long, val title: String, val description: String, val category: String)

/** Datenstrombasierter XMLTV-Leser; Sendungen unbekannter Sender werden ohne Textauswertung übersprungen. */
object XmltvParser {

    suspend fun parse(
        input: InputStream,
        onChannel: (id: String, names: List<String>) -> Unit,
        accept: (channelId: String, start: Long, end: Long) -> Boolean,
        onProgram: suspend (XmltvProgram) -> Unit,
    ) {
        val xml = XmlPullParserFactory.newInstance().newPullParser()
        xml.setInput(input, null)
        while (true) {
            when (xml.next()) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.START_TAG -> when (xml.name) {
                    "channel" -> {
                        val id = xml.getAttributeValue(null, "id").orEmpty()
                        val names = ArrayList<String>(2)
                        children(xml, "channel") { if (it == "display-name") names += xml.nextText().trim() else skip(xml) }
                        if (id.isNotEmpty()) onChannel(id, names)
                    }
                    "programme" -> {
                        val id = xml.getAttributeValue(null, "channel").orEmpty()
                        val start = time(xml.getAttributeValue(null, "start"))
                        val end = time(xml.getAttributeValue(null, "stop"))
                        if (start <= 0 || end <= start || !accept(id, start, end)) {
                            skip(xml)
                        } else {
                            var title = ""
                            var subtitle = ""
                            var description = ""
                            var category = ""
                            children(xml, "programme") { tag ->
                                when (tag) {
                                    // Mehrsprachige Einträge: Deutsch gewinnt, sonst zählt der erste.
                                    "title" -> { val de = german(xml); val t = xml.nextText().trim(); if (title.isEmpty() || de) title = t }
                                    "sub-title" -> { val t = xml.nextText().trim(); if (subtitle.isEmpty()) subtitle = t }
                                    "desc" -> { val de = german(xml); val t = xml.nextText().trim(); if (description.isEmpty() || de) description = t }
                                    "category" -> { val t = xml.nextText().trim(); if (category.isEmpty()) category = t }
                                    else -> skip(xml)
                                }
                            }
                            val text = if (subtitle.isEmpty() || description.startsWith(subtitle)) description
                            else if (description.isEmpty()) subtitle else "$subtitle\n$description"
                            onProgram(XmltvProgram(id, start, end, title, text, category))
                        }
                    }
                }
            }
        }
    }

    private fun german(xml: XmlPullParser) = xml.getAttributeValue(null, "lang")?.startsWith("de", true) == true

    private inline fun children(xml: XmlPullParser, parent: String, onTag: (String) -> Unit) {
        while (true) {
            when (xml.next()) {
                XmlPullParser.START_TAG -> onTag(xml.name)
                XmlPullParser.END_TAG -> if (xml.name == parent) return
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }

    private fun skip(xml: XmlPullParser) {
        var depth = 1
        while (depth > 0) when (xml.next()) {
            XmlPullParser.START_TAG -> depth++
            XmlPullParser.END_TAG -> depth--
            XmlPullParser.END_DOCUMENT -> return
        }
    }

    /** „20261231201500 +0100" → Millisekunden. Von Hand gelesen, weil es hunderttausendfach aufgerufen wird. */
    fun time(text: String?): Long {
        val t = text?.trim() ?: return 0
        val digits = t.takeWhile { it.isDigit() }
        if (digits.length < 8) return 0
        fun part(from: Int, to: Int) = if (digits.length >= to) digits.substring(from, to).toInt() else 0
        return try {
            val local = LocalDateTime.of(part(0, 4), part(4, 6), part(6, 8), part(8, 10), part(10, 12), part(12, 14).coerceAtMost(59))
            val zone = t.substring(digits.length).trim()
            val offset = if (zone.length >= 5 && (zone[0] == '+' || zone[0] == '-')) {
                val seconds = zone.substring(1, 3).toInt() * 3600 + zone.filter { it != ':' }.substring(3, 5).toInt() * 60
                if (zone[0] == '-') -seconds else seconds
            } else 0
            (local.toEpochSecond(ZoneOffset.UTC) - offset) * 1000
        } catch (_: RuntimeException) {
            0
        }
    }
}
