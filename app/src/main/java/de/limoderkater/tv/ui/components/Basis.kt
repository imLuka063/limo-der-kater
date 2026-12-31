package de.limoderkater.tv.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.delay

/** Grundbaustein für alles Anwählbare: klarer gelber Rahmen im Fokus, keine Größensprünge in Listen. */
@Composable
fun Fokusflaeche(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(Mass.Ecke),
    color: Color = Color.Transparent,
    focusedColor: Color = Farben.FlaecheFokus,
    contentColor: Color = Farben.Text,
    enabled: Boolean = true,
    scale: Float = 1f,
    onMenu: (() -> Unit)? = onLongClick,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = if (onMenu == null) modifier else modifier.onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            if (native.keyCode == android.view.KeyEvent.KEYCODE_MENU) {
                if (native.action == android.view.KeyEvent.ACTION_UP) onMenu()
                true
            } else false
        },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = color, contentColor = contentColor, focusedContainerColor = focusedColor, focusedContentColor = contentColor,
            pressedContainerColor = focusedColor, pressedContentColor = contentColor,
            disabledContainerColor = color.copy(alpha = color.alpha * 0.5f), disabledContentColor = Farben.TextSchwach,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = scale, pressedScale = 1f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Farben.Limo), shape = shape)),
        content = content,
    )
}

@Composable
fun LimoKnopf(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    Fokusflaeche(
        onClick, modifier.heightIn(min = 44.dp), shape = RoundedCornerShape(8.dp), enabled = enabled,
        // Primärknopf im Fokus heller statt nur umrandet: Gelb auf Gelb wäre nicht erkennbar.
        color = if (primary) Farben.Limo else Farben.FlaecheHoch, focusedColor = if (primary) Color.White else Farben.FlaecheFokus,
        contentColor = if (primary) Farben.AufLimo else Farben.Text,
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp).align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, style = Typo.Eintrag.copy(color = Color.Unspecified), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Eintrag in Kategorielisten und Menüs. */
@Composable
fun Listeneintrag(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    Fokusflaeche(onClick, modifier.fillMaxWidth(), onLongClick, color = if (selected) Farben.FlaecheHoch else Color.Transparent, enabled = enabled) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(22.dp), tint = if (selected) Farben.Limo else Farben.TextLeise)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = Typo.Eintrag, color = if (selected && icon == null) Farben.Limo else Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrEmpty()) Text(subtitle, style = Typo.Klein, color = Farben.TextLeise, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) { Spacer(Modifier.width(10.dp)); trailing() }
        }
    }
}

@Composable
fun Schalter(on: Boolean) {
    Box(
        Modifier.size(42.dp, 24.dp).clip(CircleShape).background(if (on) Farben.Limo else Farben.FlaecheFokus).padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(18.dp).clip(CircleShape).background(if (on) Farben.AufLimo else Farben.TextLeise)) }
}

/** Senderlogo auf heller Fläche-in-Dunkel; ohne Bild erscheint der Sendername als Kürzel. */
@Composable
fun Senderlogo(url: String, name: String, modifier: Modifier = Modifier) {
    var failed by remember(url) { mutableStateOf(url.isBlank()) }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Farben.FlaecheHoch), contentAlignment = Alignment.Center) {
        if (failed) {
            Text(kuerzel(name), style = Typo.KleinFett, color = Farben.TextLeise, maxLines = 1)
        } else {
            AsyncImage(url, null, Modifier.fillMaxSize().padding(5.dp), contentScale = ContentScale.Fit, onError = { failed = true })
        }
    }
}

fun kuerzel(name: String): String {
    val words = name.replace(Regex("^[A-Z]{2}\\s*[:|]\\s*"), "").split(' ', '-').filter { it.firstOrNull()?.isLetterOrDigit() == true }
    return when {
        words.isEmpty() -> "TV"
        words.size == 1 -> words[0].take(4)
        else -> words.take(3).joinToString("") { it.take(1) }
    }.uppercase()
}

@Composable
fun Plakat(url: String, title: String, modifier: Modifier = Modifier) {
    var failed by remember(url) { mutableStateOf(url.isBlank()) }
    Box(modifier.background(Farben.FlaecheHoch), contentAlignment = Alignment.Center) {
        if (failed) Text(title, Modifier.padding(10.dp), style = Typo.KleinFett, color = Farben.TextLeise, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis)
        else AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
    }
}

@Composable
fun Fortschritt(fraction: Float, modifier: Modifier = Modifier, color: Color = Farben.Limo, height: Dp = 4.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(Color(0x40FFFFFF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color))
    }
}

@Composable
fun Ladekreis(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val angle by rememberInfiniteTransition(label = "laden").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "winkel")
    Canvas(modifier.size(size)) {
        val stroke = Stroke(size.toPx() / 9, cap = StrokeCap.Round)
        val inset = stroke.width / 2
        val arc = androidx.compose.ui.geometry.Size(this.size.width - stroke.width, this.size.height - stroke.width)
        drawArc(Color(0x33FFFFFF), 0f, 360f, false, androidx.compose.ui.geometry.Offset(inset, inset), arc, style = stroke)
        drawArc(Farben.Limo, angle, 90f, false, androidx.compose.ui.geometry.Offset(inset, inset), arc, style = stroke)
    }
}

@Composable
fun Hinweis(title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
        Column(Modifier.widthIn(max = 460.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = Typo.Titel)
            Text(text, style = Typo.Text, color = Farben.TextLeise)
            if (action != null) { Spacer(Modifier.height(6.dp)); action() }
        }
    }
}

@Composable
fun Marke(text: String, color: Color = Farben.FlaecheFokus, textColor: Color = Farben.Text, modifier: Modifier = Modifier) {
    Text(text, modifier.clip(RoundedCornerShape(5.dp)).background(color).padding(horizontal = 7.dp, vertical = 2.dp), style = Typo.KleinFett, color = textColor, maxLines = 1)
}

/** Aktuelle Zeit, die sich zur vollen Minute aktualisiert. */
@Composable
fun rememberJetzt(stepMs: Long = 60_000): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(stepMs - System.currentTimeMillis() % stepMs + 20); value = System.currentTimeMillis() }
    }
    return now
}

/** Setzt den Fokus, sobald das Ziel sichtbar ist; bei noch leeren Listen mit kurzem Nachfassen. */
@Composable
fun FokusStart(requester: FocusRequester, vararg keys: Any?, enabled: Boolean = true) {
    LaunchedEffect(*keys, enabled) {
        if (enabled) repeat(12) {
            delay(40)
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
}

@Composable
fun Zeile(label: String, value: String, style: TextStyle = Typo.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.weight(1f), style = style, color = Farben.TextLeise)
        Text(value, style = style)
    }
}
