package de.limoderkater.tv

import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import de.limoderkater.tv.data.backup.BackupManager
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.ui.settings.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** Bedient die echte App (Datenbank, Netzwerk, Oberfläche) mit Fernbedienungstasten gegen einen erfundenen Anbieter. */
class AppTest : AppBasis() {
    @Test fun `Einrichtung zeigt alle Wege`() {
        warte("Mit dem Smartphone")
        bild("01_einrichtung")
        compose.onAllNodesWithText("Xtream Codes").onFirst().assertExists()
    }

    @Test fun `Falsches Passwort wird erklärt und nicht gespeichert`() = lauf {
        val fehler = quellen.save(SourceEntity(name = "X", type = SourceType.XTREAM, url = anbieter.adresse, username = "limo", password = "falsch")).exceptionOrNull()
        assertEquals("Benutzername oder Passwort ist falsch.", fehler?.message)
        assertTrue(quellen.all().isEmpty())
    }

    @Test fun `Abgleich behält Umbenennungen und Backup stellt sie wieder her`() = lauf {
        val id = quelle()
        val kanal = katalog.channel("C$id:100")!!
        assertEquals("Hafen TV", kanal.name)
        assertNotNull(guide.nowNext(kanal).now)
        katalog.updateChannel(kanal.copy(customName = "Mein Hafen", hidden = true))
        profile.toggleFavorite("C$id:101", ContentKind.LIVE)
        quellen.sync(id, withEpg = false).getOrThrow()
        assertEquals("Mein Hafen", katalog.channel("C$id:100")!!.displayName)

        val backup = feld<BackupManager>(vm, "backup")
        val datei = backup.export("kater")
        assertTrue("geheim" !in datei.decodeToString())
        quellen.delete(quellen.byId(id)!!)
        assertEquals(null, katalog.channel("C$id:100"))
        backup.restore(datei, "kater")
        val neu = quellen.all().single()
        quellen.sync(neu.id, withEpg = false).getOrThrow()
        assertEquals("Mein Hafen", katalog.channel("C${neu.id}:100")!!.displayName)
        assertTrue(katalog.channel("C${neu.id}:100")!!.hidden)
        assertTrue(feld<LimoDatabase>(quellen, "db").user().allFavorites().any { it.itemKey == "C${neu.id}:101" })
    }

    @Test fun `Kinderprofil sieht nur freigegebene Kategorien`() = lauf {
        val id = quelle()
        profile.save(de.limoderkater.tv.data.db.ProfileEntity(name = "Kids", isKids = true))
        val kind = profile.profiles.first { it.size == 2 }.first { it.isKids }
        profile.activate(kind.id)
        assertTrue(katalog.categories(ContentKind.LIVE).first().none { it.sourceId == id })
        assertEquals(0, katalog.searchChannels("hafen").size)
        profile.setWhitelisted(kind.id, listOf("K$id:LIVE:4"), true)
        assertEquals(listOf("Kinder"), katalog.categories(ContentKind.LIVE).first().map { it.name })
        assertEquals(1, katalog.searchChannels("hafen").size)
    }

    @Test fun `Rundgang mit der Fernbedienung`() {
        lauf {
            val id = quelle()
            profile.toggleFavorite("C$id:101", ContentKind.LIVE); profile.toggleFavorite("C$id:105", ContentKind.LIVE); profile.toggleFavorite("C$id:112", ContentKind.LIVE)
            val now = System.currentTimeMillis()
            profile.saveHistory(historie("M$id:1003", ContentKind.MOVIE, "Das blaue Haus", "${anbieter.adresse}/bild?h=1&n=6&t=D", 2_400_000, 6_000_000, now))
            listOf(100, 104, 107, 109).forEachIndexed { i, n -> profile.saveHistory(historie("C$id:$n", ContentKind.LIVE, "Sender", "", 0, 0, now - i * 1000)) }
            feld<de.limoderkater.tv.data.settings.SettingsStore>(vm, "store").update { it.copy(onboardingDone = true, livePreview = false, updateCheck = false, updateRepo = "") }
        }
        warte("Deine Favoriten"); bild("02_start")
        menue("Live-TV"); warte("Hafen TV"); taste(KeyEvent.KEYCODE_DPAD_DOWN, 2); bild("03_live")
        menue("TV-Guide"); warte("Hafen TV"); taste(KeyEvent.KEYCODE_DPAD_DOWN, 2); taste(KeyEvent.KEYCODE_DPAD_RIGHT); bild("04_guide")
        taste(KeyEvent.KEYCODE_DPAD_CENTER); bild("05_guide_details"); taste(KeyEvent.KEYCODE_BACK)
        // Studio Acht bietet Replay: in die Vergangenheit blättern, „Zurück" führt erst wieder zu jetzt.
        taste(KeyEvent.KEYCODE_DPAD_DOWN); taste(KeyEvent.KEYCODE_DPAD_LEFT, 8); bild("05_guide_vergangen")
        taste(KeyEvent.KEYCODE_BACK); bild("05_guide_jetzt"); assertTrue(zeigt("Jetzt")); taste(KeyEvent.KEYCODE_DPAD_UP)
        menue("Filme"); warte("Fernweh"); bild("06_filme")
        menue("Serien"); warte("Hafenwache"); bild("07_serien")
        taste(KeyEvent.KEYCODE_DPAD_RIGHT, 2); taste(KeyEvent.KEYCODE_DPAD_CENTER); warte("Folge 1"); bild("08_serie"); taste(KeyEvent.KEYCODE_BACK)
        menue("Favoriten"); warte("Nordlicht"); bild("09_favoriten")
        menue("Aufnahmen"); warte("Verpasst?"); bild("10_aufnahmen"); taste(KeyEvent.KEYCODE_DPAD_CENTER); bild("10_replay"); taste(KeyEvent.KEYCODE_BACK)
        menue("Suche"); bild("11_suche")
        menue("Einstellungen"); warte("Quelle hinzufügen"); bild("12_einstellungen")
        for ((n, titel, erwartet) in listOf(
            Triple("13_sender", "Kategorien & Sender", "Vollprogramme"), Triple("14_wiedergabe", "Wiedergabe", "Puffergröße"), Triple("15_guide", "TV-Guide", "Guide aktualisieren"),
            Triple("16_aufnahme", "Aufnahme", "Speicherziel"), Triple("17_profile", "Profile", "Neues Kinderprofil"), Triple("18_schutz", "Kindersicherung", "PIN festlegen"),
            Triple("19_netzwerk", "Netzwerk", "DNS über HTTPS"), Triple("20_backup", "Backup", "Backup erstellen"), Triple("21_system", "System & Diagnose", "Internet-Speedtest"),
        )) {
            runter(titel); taste(KeyEvent.KEYCODE_DPAD_CENTER); warte(erwartet); bild(n)
        }
        menue("Multi-Screen"); bild("22_multi")
        taste(KeyEvent.KEYCODE_DPAD_CENTER); warte("Hafen TV"); bild("23_multi_auswahl"); taste(KeyEvent.KEYCODE_BACK, 2)
    }
}
