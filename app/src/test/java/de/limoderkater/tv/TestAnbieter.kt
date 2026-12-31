package de.limoderkater.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Erfundener Xtream-Anbieter mit Sendern, Guide, Filmen und Serien. */
class TestAnbieter(private val senderJeKategorie: Int = 12) {
    val server = MockWebServer().apply { dispatcher = Antworten() }
    val adresse get() = server.url("/").toString().trimEnd('/')

    private val kategorien = listOf("Vollprogramme", "Nachrichten", "Dokus", "Sport", "Kinder", "Musik")
    private val sender = listOf("Hafen TV", "Nordlicht", "Kanal Süd", "Studio Acht", "Stadtblick", "Panorama", "Leuchtturm", "Mosaik", "Horizont", "Rheinwelle", "Alpenblick", "Kompass")
    private val sendungen = listOf("Morgenrunde", "Tierärzte im Einsatz", "Nachrichten", "Küche für zwei", "Hafenkante", "Das Quiz am Abend", "Wetter und Region", "Geheimnisse der Tiefsee", "Spätfilm: Der Leuchtturmwärter")
    private val filme = listOf("Der Leuchtturmwärter", "Sieben Tage Regen", "Nachtzug nach Osten", "Das blaue Haus", "Limonade im Winter", "Ein Kater kommt selten allein", "Stille Post", "Unter der Brücke", "Fernweh", "Die letzte Fähre", "Rückenwind", "Kleine Fluchten")
    private val serien = listOf("Hafenwache", "Die Nachbarn", "Spurensuche Nord", "Zimmer 14", "Bergdoktorin", "Kurz vor Mitternacht")

    private inner class Antworten : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.requestUrl!!
            return when {
                url.encodedPath == "/bild" -> bild(url.queryParameter("n")!!.toInt(), url.queryParameter("t").orEmpty(), url.queryParameter("h") != null)
                url.encodedPath == "/xmltv.php" -> gzip(xmltv())
                url.encodedPath == "/player_api.php" && url.queryParameter("password") != "geheim" -> json("""{"user_info":{"auth":0}}""")
                url.encodedPath == "/player_api.php" -> json(api(url.queryParameter("action")))
                // Live-Streams bleiben im Ladezustand: Echte Decoder gibt es im Test nicht.
                url.encodedPath.startsWith("/live/") -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                url.encodedPath == "/hls/liste.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-KEY:METHOD=AES-128,URI=\"schluessel\"\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts\n")
                url.encodedPath == "/hls/schluessel" -> MockResponse().setBody(Buffer().write(SCHLUESSEL))
                url.encodedPath == "/hls/a.ts" -> MockResponse().setBody(Buffer().write(geheim("Erstes Segment ", 7)))
                url.encodedPath == "/hls/b.ts" -> MockResponse().setBody(Buffer().write(geheim("Zweites Segment", 8)))
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    private fun json(text: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(text)
    private fun gzip(text: String) = MockResponse().setBody(Buffer().write(ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()))
    private fun liste(items: List<String>) = items.joinToString(",", "[", "]")

    private fun api(action: String?): String = when (action) {
        null -> """{"user_info":{"auth":1,"status":"Active","exp_date":"1830000000","max_connections":"2"},"server_info":{"timezone":"Europe/Berlin"}}"""
        "get_live_categories" -> liste(kategorien.mapIndexed { i, n -> """{"category_id":"$i","category_name":"$n"}""" })
        "get_vod_categories" -> """[{"category_id":"1","category_name":"Neu im Programm"},{"category_id":2,"category_name":"Drama"}]"""
        "get_series_categories" -> """[{"category_id":"1","category_name":"Krimi"}]"""
        "get_live_streams" -> liste(List(kategorien.size * senderJeKategorie) { i ->
            """{"num":${i + 1},"name":"${sender[i % sender.size]}${if (i >= sender.size) " ${i / sender.size + 1}" else ""}","stream_id":${100 + i},"stream_icon":"$adresse/bild?n=$i&t=${sender[i % sender.size].take(1)}","epg_channel_id":"k$i","category_id":"${i / senderJeKategorie}","tv_archive":${if (i % 3 == 0) 1 else 0},"tv_archive_duration":"5"}"""
        })
        "get_vod_streams" -> liste(List(48) { i ->
            """{"name":"${filme[i % filme.size]}${if (i >= filme.size) " ${i / filme.size + 1}" else ""}","stream_id":${1000 + i},"stream_icon":"$adresse/bild?h=1&n=${i + 3}&t=${filme[i % filme.size].take(1)}","rating":"${6 + i % 4}.${i % 10}","category_id":"${1 + i % 2}","container_extension":"mkv","added":"${1_760_000_000 + i}"}"""
        })
        "get_series" -> liste(serien.mapIndexed { i, n ->
            """{"name":"$n","series_id":${50 + i},"cover":"$adresse/bild?h=1&n=${i + 20}&t=${n.take(1)}","plot":"Zwischen Kränen und Containern löst ein kleines Team Fälle, die sonst niemand haben will. Jede Spur führt zurück an den Kai.","cast":"Mara Lind, Jonas Behrend","director":"Eva Sommer","genre":"Krimi","releaseDate":"2024-03-01","rating":"8","category_id":"1"}"""
        })
        "get_series_info" -> """{"info":{},"episodes":{${(1..2).joinToString(",") { s -> "\"$s\":" + liste((1..8).map { e -> """{"id":"$s$e","episode_num":$e,"title":"Folge $e: ${sendungen[e % sendungen.size]}","container_extension":"mp4","season":$s,"info":{"duration_secs":2640,"plot":"Ein Anruf in der Nacht bringt alles durcheinander."}}""" }) }}}}"""
        "get_vod_info" -> """{"info":{"plot":"Ein alter Leuchtturmwärter bekommt unerwartet Besuch und muss sich entscheiden, ob er sein Licht noch einmal entzündet.","cast":"Mara Lind, Jonas Behrend","director":"Eva Sommer","genre":"Drama","releasedate":"2025-02-11","duration_secs":6540,"youtube_trailer":"abc"},"movie_data":{}}"""
        else -> "[]"
    }

    private fun xmltv() = buildString {
        val zeit = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)
        append("<tv>")
        val jetzt = Instant.now().epochSecond / 1800 * 1800
        for (k in 0 until kategorien.size * senderJeKategorie) {
            append("""<channel id="k$k"><display-name>K$k</display-name></channel>""")
            var t = jetzt - 6 * 3600 - (k % 3) * 900
            var n = k
            while (t < jetzt + 24 * 3600) {
                val dauer = listOf(1800, 2700, 3600, 5400)[(n + k) % 4]
                append("""<programme channel="k$k" start="${zeit.format(Instant.ofEpochSecond(t))} +0000" stop="${zeit.format(Instant.ofEpochSecond(t + dauer))} +0000"><title>${sendungen[n % sendungen.size]}</title><desc>Geschichten aus der Region, dazu Gäste im Studio und ein Blick auf den kommenden Tag.</desc></programme>""")
                t += dauer; n++
            }
        }
        append("</tv>")
    }

    private fun bild(n: Int, text: String, hoch: Boolean): MockResponse {
        val (w, h) = if (hoch) 240 to 360 else 200 to 120
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val farbe = android.graphics.Color.HSVToColor(floatArrayOf(n * 47f % 360, 0.42f, if (hoch) 0.42f else 0.85f))
        if (hoch) canvas.drawColor(farbe)
        canvas.drawText(text, w / 2f, h * 0.62f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (hoch) 0xCCFFFFFF.toInt() else farbe; textSize = h * if (hoch) 0.4f else 0.8f; textAlign = Paint.Align.CENTER; isFakeBoldText = true })
        val out = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(out.toByteArray()))
    }

    private fun geheim(text: String, folge: Int): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(SCHLUESSEL, "AES"), IvParameterSpec(ByteArray(16).also { it[15] = folge.toByte() })); doFinal(text.toByteArray())
    }
    private companion object { val SCHLUESSEL = ByteArray(16) { it.toByte() } }
}
