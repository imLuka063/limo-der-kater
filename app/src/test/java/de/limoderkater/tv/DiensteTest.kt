package de.limoderkater.tv

import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.network.HttpClients
import de.limoderkater.tv.data.recording.StreamRecorder
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.domain.StreamRequest
import de.limoderkater.tv.ui.setup.SetupViewModel
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress

/** Dienste ohne eigene Oberfläche sowie der Player. */
class DiensteTest : AppBasis() {

    @Test fun `Einrichtung vom Smartphone samt Backup`() = lauf {
        val setup = ViewModelProvider(activity)[SetupViewModel::class.java]
        val manager = activity.getSystemService(ConnectivityManager::class.java)
        val adresse = ReflectionHelpers.callConstructor(LinkAddress::class.java, ClassParameter.from(InetAddress::class.java, InetAddress.getByName("192.168.0.9")), ClassParameter.from(Int::class.javaPrimitiveType!!, 24))
        shadowOf(manager).setLinkProperties(manager.activeNetwork, LinkProperties().apply { setLinkAddresses(listOf(adresse)) })
        setup.lan.start()
        val basis = setup.lan.state.value.address!!.replace("192.168.0.9", "127.0.0.1")
        val http = OkHttpClient()
        fun senden(pfad: String, body: okhttp3.RequestBody? = null) = http.newCall(Request.Builder().url("$basis/$pfad").apply { if (body != null) post(body) }.build()).execute().use { it.code to it.body.bytes() }

        assertTrue(senden("").second.decodeToString().contains("Quelle hinzufügen"))
        assertEquals(404, http.newCall(Request.Builder().url(basis.dropLast(3) + "xyz/").build()).execute().use { it.code })
        val falsch = senden("quelle", FormBody.Builder().add("art", "XTREAM").add("url", anbieter.adresse).add("benutzer", "limo").add("passwort", "nein").build())
        assertEquals(400 to "Benutzername oder Passwort ist falsch.", falsch.first to falsch.second.decodeToString())
        val richtig = senden("quelle", FormBody.Builder().add("art", "XTREAM").add("name", "Wohnzimmer").add("url", anbieter.adresse).add("benutzer", "limo").add("passwort", "geheim").build())
        assertEquals(200, richtig.first)
        assertEquals("Wohnzimmer", quellen.all().single().name)

        val datei = senden("datei?name=Eigene%20Liste.m3u", "#EXTM3U\n#EXTINF:-1,Garten\nhttp://x/1.ts\n".toRequestBody())
        assertEquals(datei.second.decodeToString(), 200, datei.first)
        assertEquals(2, quellen.all().size)
        val backup = senden("backup", FormBody.Builder().add("passwort", "kater").build())
        assertEquals(200, backup.first)
        quellen.all().forEach { quellen.delete(it) }
        assertEquals(400, senden("wiederherstellen", ("falsch\n".toByteArray() + backup.second).toRequestBody()).first)
        assertEquals(200, senden("wiederherstellen", ("kater\n".toByteArray() + backup.second).toRequestBody()).first)
        assertEquals(setOf("Wohnzimmer", "Eigene Liste"), quellen.all().map { it.name }.toSet())
        setup.lan.stop()
    }

    @Test fun `Aufnahme entschlüsselt HLS ohne doppelte Segmente`() = lauf {
        val recorder = StreamRecorder(activity, feld(feld<Any>(vm, "speed"), httpFeld()))
        val out = ByteArrayOutputStream()
        val ende = System.currentTimeMillis() + 4_000
        recorder.record({ StreamRequest("${anbieter.adresse}/hls/liste.m3u8", "Test", isLive = true) }, out, { ende }, Long.MAX_VALUE) {}
        assertEquals("Erstes Segment Zweites Segment", out.toString())
    }
    private fun httpFeld() = feld<Any>(vm, "speed").javaClass.declaredFields.first { it.type == HttpClients::class.java }.name

    @Test fun `25000 Sender werden flott geladen und durchsucht`() = lauf {
        val datei = File(activity.filesDir, "gross.m3u")
        datei.bufferedWriter().use { w -> w.write("#EXTM3U\n"); repeat(25_000) { w.write("#EXTINF:-1 tvg-id=\"s$it\" group-title=\"Gruppe ${it % 120}\",Sender Nummer $it\nhttp://x/$it.ts\n") } }
        val id = quellen.save(SourceEntity(name = "Groß", type = SourceType.M3U_FILE, url = datei.path)).getOrThrow()
        val t0 = System.nanoTime(); quellen.sync(id, withEpg = false).getOrThrow(); val laden = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime(); val treffer = katalog.searchChannels("nummer 2499"); val suche = (System.nanoTime() - t1) / 1_000_000
        val t2 = System.nanoTime(); assertEquals(25_000, katalog.channelKeys(CatalogFilter.All).size); val liste = (System.nanoTime() - t2) / 1_000_000
        println("MESSUNG laden=${laden}ms suche=${suche}ms schluessel=${liste}ms")
        assertEquals(11, treffer.size)
        assertTrue("Laden $laden ms", laden < 20_000)
        assertTrue("Suche $suche ms", suche < 1_000)
    }

    @Test fun `Player mit Einblendungen und Zifferntasten`() {
        lauf {
            quelle()
            feld<de.limoderkater.tv.data.settings.SettingsStore>(vm, "store").update { it.copy(onboardingDone = true, livePreview = false, updateCheck = false) }
        }
        menue("Live-TV"); warte("Hafen TV"); taste(KeyEvent.KEYCODE_DPAD_DOWN); taste(KeyEvent.KEYCODE_DPAD_CENTER)
        warte("Nordlicht"); bild("30_player")
        taste(KeyEvent.KEYCODE_DPAD_RIGHT); bild("31_player_steuerung")
        taste(KeyEvent.KEYCODE_MENU); warte("Tonversatz"); bild("32_player_menue"); taste(KeyEvent.KEYCODE_BACK, 2)
        taste(KeyEvent.KEYCODE_1); taste(KeyEvent.KEYCODE_4); bild("33_player_nummer"); zeit(2500)
        taste(KeyEvent.KEYCODE_INFO); bild("34_player_info"); warte("Nordlicht 2"); zeit(6000)
        taste(KeyEvent.KEYCODE_DPAD_LEFT); bild("35_player_liste")
    }
}
