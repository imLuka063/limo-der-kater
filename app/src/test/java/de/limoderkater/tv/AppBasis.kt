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

/** Startet die echte App und bedient sie wie mit der Fernbedienung. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-w960dp-h540dp-land-television-xhdpi")
abstract class AppBasis {
    @get:Rule val compose = createEmptyComposeRule()
    protected val anbieter = TestAnbieter()
    protected lateinit var scenario: ActivityScenario<MainActivity>
    protected lateinit var activity: MainActivity
    protected lateinit var vm: SettingsViewModel

    @Before fun start() {
        // Robolectric lädt seine nativen Puffer-Klassen beim ersten Gebrauch. Geschieht das erst beim Start des
        // Players, bricht die JVM unter Linux ab (JniConstants: Class not found). Deshalb hier einmal vorab.
        android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
        // Fernseher haben keinen Touchscreen: Nur ohne Touch-Modus zeigt Android den Fokus.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity = it; vm = ViewModelProvider(it)[SettingsViewModel::class.java] }
    }

    @After fun ende() { scenario.close(); anbieter.server.shutdown() }

    @Suppress("UNCHECKED_CAST")
    protected fun <T> feld(ziel: Any, name: String): T = ziel.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(ziel) as T
    protected val quellen get() = feld<SourceRepository>(vm, "sourceRepo")
    protected val katalog get() = feld<CatalogRepository>(vm, "catalog")
    protected val guide get() = feld<EpgRepository>(vm, "epg")
    protected val profile get() = feld<ProfileRepository>(vm, "profileRepo")

    /** Arbeitet im Hintergrund und hält dabei den Hauptthread am Laufen, wie es auf dem Gerät auch wäre. */
    protected fun <T> lauf(block: suspend () -> T): T {
        val arbeit = CoroutineScope(Dispatchers.IO).async { runCatching { block() } }
        val ende = System.currentTimeMillis() + 60_000
        while (!arbeit.isCompleted) {
            check(System.currentTimeMillis() < ende) { "Zeitlimit von 60 Sekunden überschritten" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return runBlocking { arbeit.await() }.getOrThrow()
    }

    /** Lässt Uhr, Animationen und Hintergrundarbeit für die angegebene Zeit weiterlaufen. */
    protected fun zeit(ms: Long) = repeat((ms / 20).toInt().coerceAtLeast(1)) { compose.mainClock.advanceTimeBy(20); shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS); Thread.sleep(4) }
    protected fun zeigt(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    protected fun warte(text: String) {
        val ende = System.currentTimeMillis() + 15_000
        while (!zeigt(text)) {
            if (System.currentTimeMillis() > ende) { bild("fehler_$text"); throw AssertionError("„$text“ erscheint nicht") }
            zeit(100)
        }
    }
    protected fun taste(code: Int, mal: Int = 1) = repeat(mal) {
        // Wie auf dem Gerät bekommt ein offener Dialog die Tasten, sonst das Hauptfenster.
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
        fun senden(event: KeyEvent) { if (dialog != null) dialog.dispatchKeyEvent(event) else activity.dispatchKeyEvent(event) }
        senden(KeyEvent(KeyEvent.ACTION_DOWN, code)); zeit(40)
        senden(KeyEvent(KeyEvent.ACTION_UP, code)); zeit(220)
    }
    protected fun bild(name: String) { zeit(800); Thread.sleep(400); zeit(700); captureScreenRoboImage("build/bilder/$name.png")
        // Erst das Zeichnen startet die Überblendung der Bilder; das zweite Foto zeigt das Ergebnis.
        zeit(500); captureScreenRoboImage("build/bilder/$name.png")
    }
    protected fun fokus(text: String) = compose.onAllNodes(isFocused() and (hasText(text) or hasContentDescription(text) or hasAnyDescendant(hasText(text)) or hasAnyDescendant(hasContentDescription(text)))).fetchSemanticsNodes().isNotEmpty()

    protected fun runter(titel: String) { repeat(12) { if (fokus(titel)) return; taste(KeyEvent.KEYCODE_DPAD_DOWN) }; bild("fehler_$titel"); throw AssertionError("$titel nicht erreichbar") }

    protected val menuepunkte = listOf("Start", "Live-TV", "TV-Guide", "Filme", "Serien", "Favoriten", "Aufnahmen", "Suche", "Multi-Screen", "Einstellungen")
    /** Mit dem Steuerkreuz nach links in die Leiste und dort zum Ziel, wie auf dem Sofa. */
    protected fun menue(titel: String) {
        var schritte = 0
        while (menuepunkte.none { fokus(it) && zeigt("Multi-Screen") }) { if (++schritte > 12) { bild("fehler_menue_$titel"); throw AssertionError("Leiste nicht erreichbar: $titel") }; taste(KeyEvent.KEYCODE_DPAD_LEFT) }
        val von = menuepunkte.indexOfFirst { fokus(it) }; val nach = menuepunkte.indexOf(titel)
        taste(if (nach > von) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP, kotlin.math.abs(nach - von))
        assertTrue("Fokus auf $titel", fokus(titel))
        if (titel == "TV-Guide") bild("00_leiste")
        taste(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    protected suspend fun quelle(): Long {
        val id = quellen.save(SourceEntity(name = "Zuhause", type = SourceType.XTREAM, url = anbieter.adresse, username = "limo", password = "geheim")).getOrThrow()
        quellen.sync(id, withEpg = false).getOrThrow()
        guide.sync(id).getOrThrow()
        return id
    }

    protected suspend fun historie(key: String, kind: ContentKind, title: String, image: String, position: Long, duration: Long, at: Long) =
        de.limoderkater.tv.data.db.HistoryEntity(profileId = profile.viewer().profileId, itemKey = key, kind = kind, title = title, image = image, positionMs = position, durationMs = duration, watchedAt = at)
}
