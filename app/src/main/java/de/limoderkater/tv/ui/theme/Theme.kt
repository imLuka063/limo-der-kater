package de.limoderkater.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import de.limoderkater.tv.R

/** Farben: neutrales Obsidian, Zitronengelb ausschließlich für Fokus und Auswahl. */
object Farben {
    val Obsidian = Color(0xFF0E1012)
    val Flaeche = Color(0xFF171A1E)
    val FlaecheHoch = Color(0xFF21252B)
    val FlaecheFokus = Color(0xFF2D323A)
    val Linie = Color(0xFF2A2F36)
    val Text = Color(0xFFF4F2EB)
    val TextLeise = Color(0xFFB3B7BC)
    val TextSchwach = Color(0xFF858B93)
    val Limo = Color(0xFFF7D947)
    val AufLimo = Color(0xFF1B1804)
    val Live = Color(0xFFF0604A)
    val Gut = Color(0xFF86CFA9)
    val Schleier = Color(0xCC0A0B0D)

    /** Ruhige Profilfarben mit ausreichend Kontrast zu dunkler Schrift. */
    val Profile = listOf(Limo, Color(0xFFE99A5B), Color(0xFF86CFA9), Color(0xFF86B6E0), Color(0xFFD59AC4), Color(0xFFC9C4B8))
}

/** Raster und Schutzränder für 960 × 540 dp; 5 % je Seite bleiben frei. */
object Mass {
    val RandSeite = 48.dp
    val RandOben = 27.dp
    val LeisteZu = 92.dp
    val LeisteAuf = 236.dp
    val Abstand = 12.dp
    val Ecke = 10.dp
}

@OptIn(ExperimentalTextApi::class)
private fun schnitt(weight: Int) = Font(R.font.atkinson_next, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

/** Atkinson Hyperlegible Next wurde für maximale Unterscheidbarkeit gezeichnet und liest sich aus drei Metern gut. */
val Schrift = FontFamily(schnitt(400), schnitt(500), schnitt(600), schnitt(700))

object Typo {
    private fun stil(size: Int, line: Int, weight: Int, spacing: Double = 0.0) =
        TextStyle(fontFamily = Schrift, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = spacing.sp, color = Farben.Text)
    val Riesig = stil(40, 44, 700, -0.5)
    val Titel = stil(26, 32, 700, -0.2)
    val Abschnitt = stil(18, 24, 600)
    val Eintrag = stil(16, 21, 500)
    val Text = stil(15, 21, 400)
    val Klein = stil(13, 17, 400)
    val KleinFett = stil(13, 17, 600)
}

@Composable
fun LimoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Farben.Limo, onPrimary = Farben.AufLimo, background = Farben.Obsidian, onBackground = Farben.Text,
            surface = Farben.Flaeche, onSurface = Farben.Text, surfaceVariant = Farben.FlaecheHoch, onSurfaceVariant = Farben.TextLeise,
            border = Farben.Limo, error = Farben.Live,
        ),
        content = content,
    )
}
