package de.limoderkater.tv

import de.limoderkater.tv.core.Krypto
import de.limoderkater.tv.data.epg.XmltvParser
import de.limoderkater.tv.data.epg.XmltvProgram
import de.limoderkater.tv.data.recording.HlsPlaylist
import de.limoderkater.tv.data.settings.AspectMode
import de.limoderkater.tv.data.source.CatchupUrls
import de.limoderkater.tv.data.source.M3uEntry
import de.limoderkater.tv.data.source.M3uParser
import de.limoderkater.tv.data.update.UpdateManager
import de.limoderkater.tv.domain.CatchupType
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.player.videoRect
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

/** Prüft alle Leser und Rechenwege, die ohne Bildschirm auskommen. */
@RunWith(RobolectricTestRunner::class)
class LeserTest {
    private fun m3u(text: String): List<M3uEntry> = buildList { M3uParser.parse(text.trimIndent().reader().buffered()) { add(it) } }

    @Test fun `M3U mit Attributen, Komma im Titel und Kopfzeilen`() {
        var epg = ""
        val list = ArrayList<M3uEntry>()
        M3uParser.parse(
            """
            #EXTM3U url-tvg="http://epg.test/guide.xml.gz"
            #EXTINF:-1 tvg-id="eins.de" tvg-logo="http://x/l,1.png" group-title="Voll, Programm" tvg-chno="7",Eins, HD
            #EXTVLCOPT:http-user-agent=Kater/1
            http://x/live/1.ts|Referer=http://ref/&User-Agent=Limo%2F2
            """.trimIndent().reader().buffered(),
            { epg = it.epgUrl },
        ) { list += it }
        assertEquals("http://epg.test/guide.xml.gz", epg)
        val e = list.single()
        assertEquals("Eins, HD", e.name)
        assertEquals("Voll, Programm", e.group)
        assertEquals("http://x/live/1.ts", e.url)
        assertEquals("Limo/2", e.userAgent)
        assertEquals("http://ref/", e.referrer)
        assertEquals("7", e.attr("tvg-chno"))
        assertEquals(ContentKind.LIVE, e.kind)
    }

    @Test fun `M3U erkennt Filme und Folgen`() {
        val list = m3u(
            """
            #EXTM3U
            #EXTINF:-1,Der Film (2024)
            http://x/movie/u/p/1.mkv
            #EXTINF:-1,Die Serie S02E05 Titel
            http://x/series/u/p/2.mp4
            #EXTINF:-1,Sender S1
            http://x/3
            """,
        )
        assertEquals(listOf(ContentKind.MOVIE, ContentKind.EPISODE, ContentKind.LIVE), list.map { it.kind })
        assertEquals("Die Serie", list[1].seriesTitle)
        assertEquals(2 to 5, list[1].season to list[1].episode)
    }

    @Test fun `M3U mit 25000 Sendern bleibt schnell`() {
        val text = buildString { append("#EXTM3U\n"); repeat(25_000) { append("#EXTINF:-1 tvg-id=\"s$it\" group-title=\"G${it % 80}\",Sender $it\nhttp://x/$it.ts\n") } }
        val start = System.nanoTime()
        assertEquals(25_000, m3u(text).size)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
    }

    @Test fun `XMLTV mit Zeitzone, Deutsch zuerst und Filter`() = runTest {
        val xml = """<?xml version="1.0"?><tv>
            <channel id="a"><display-name>Eins</display-name><icon src="x"/></channel>
            <programme channel="a" start="20260701200000 +0200" stop="20260701213000 +0200">
              <title lang="en">News</title><title lang="de">Nachrichten</title><sub-title>Spezial</sub-title><desc>Text &amp; mehr</desc><credits><actor>X</actor></credits></programme>
            <programme channel="b" start="20260701200000" stop="20260701210000"><title>Weg</title></programme></tv>"""
        val names = HashMap<String, List<String>>(); val out = ArrayList<XmltvProgram>()
        XmltvParser.parse(xml.byteInputStream(), { id, n -> names[id] = n }, { id, _, _ -> id == "a" }) { out += it }
        assertEquals(listOf("Eins"), names["a"])
        val p = out.single()
        assertEquals("Nachrichten", p.title)
        assertEquals("Spezial\nText & mehr", p.description)
        assertEquals(Instant.parse("2026-07-01T18:00:00Z").toEpochMilli(), p.start)
        assertEquals(90 * 60_000L, p.end - p.start)
        assertEquals(0, XmltvParser.time("kaputt"))
    }

    @Test fun `Catch-up-Adressen`() {
        val s = Instant.parse("2026-07-01T18:00:00Z").epochSecond
        fun url(type: CatchupType, url: String, template: String = "") = CatchupUrls.build(type, url, template, s, s + 3600, s + 7200)
        assertEquals("http://h/x.m3u8?utc=$s&lutc=${s + 7200}", url(CatchupType.SHIFT, "http://h/x.m3u8"))
        assertEquals("http://h/x?a=$s&d=60", url(CatchupType.APPEND, "http://h/x", "?a=\${start}&d={duration:60}"))
        assertEquals("http://h/2026-07-01/18", url(CatchupType.DEFAULT, "", "http://h/{utc:Y-m-d}/{utc:H}"))
        assertEquals("http://h/k/index-$s-3600.m3u8?token=1", url(CatchupType.FLUSSONIC, "http://h/k/index.m3u8?token=1"))
        assertEquals("http://h:80/timeshift/u/p/60/2026-07-01:18-00/12.ts", url(CatchupType.XTREAM, "http://h:80/live/u/p/12.ts"))
        assertEquals("http://h/timeshift/u/p/60/2026-07-01:20-00/12.m3u8", CatchupUrls.xtream("http://h", "u", "p", "12", s, s + 3600, "Europe/Berlin", "m3u8"))
        assertNull(url(CatchupType.NONE, "http://h"))
    }

    @Test fun `HLS für Aufnahmen`() {
        val base = "http://h/a/master.m3u8".toHttpUrl()
        val master = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"ton\",URI=\"a.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=900,AUDIO=\"ton\"\ngetrennt.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=300,CODECS=\"a,b\"\nklein.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=500\ngross.m3u8"
        assertEquals("http://h/a/gross.m3u8", HlsPlaylist.bestVariant(master, base))
        val media = HlsPlaylist.media("#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:9\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\",IV=0x01\n#EXTINF:4,\n1.ts\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:4,\n2.ts\n#EXT-X-ENDLIST", base)
        assertEquals(listOf(9L, 10L), media.segments.map { it.sequence })
        assertEquals("http://h/a/k", media.segments[0].keyUrl)
        assertEquals(1.toByte(), media.segments[0].iv!![15])
        assertNull(media.segments[1].keyUrl)
        assertTrue(media.ended)
        assertEquals(listOf(1, 2), HlsPlaylist.sequenceIv(258).takeLast(2).map { it.toInt() })
    }

    @Test fun `Verschlüsselung erkennt falsches Passwort`() {
        val (salt, iv, data) = Krypto.verschluesseln("Geheim äöü".toByteArray(), "kater")
        assertArrayEquals("Geheim äöü".toByteArray(), Krypto.entschluesseln(salt, iv, data, "kater"))
        assertNull(Krypto.entschluesseln(salt, iv, data, "hund"))
    }

    @Test fun `Versionsvergleich und Bildformat`() {
        assertTrue(UpdateManager.isNewer("1.0.10", "1.0.9"))
        assertTrue(UpdateManager.isNewer("1.1", "1.0.9"))
        assertFalse(UpdateManager.isNewer("1.0.0", "1.0.0"))
        assertEquals(1440 to 1080, videoRect(AspectMode.FIT, 720, 576, 16f / 15, 1920, 1080))
        assertEquals(1920 to 1440, videoRect(AspectMode.ZOOM, 720, 576, 16f / 15, 1920, 1080))
        assertEquals(1920 to 1080, videoRect(AspectMode.STRETCH, 720, 576, 1f, 1920, 1080))
    }
}
