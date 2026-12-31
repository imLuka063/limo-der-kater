package de.limoderkater.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import de.limoderkater.tv.R
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.launch

@Composable
fun LimoDialog(onDismiss: () -> Unit, width: Dp = 460.dp, alignment: Alignment = Alignment.Center, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().padding(horizontal = Mass.RandSeite, vertical = Mass.RandOben), contentAlignment = alignment) {
            Column(
                Modifier.width(width).clip(RoundedCornerShape(14.dp)).background(Farben.Flaeche)
                    .border(1.dp, Farben.Linie, RoundedCornerShape(14.dp)).padding(22.dp),
                content = content,
            )
        }
    }
}

data class MenuPunkt(val title: String, val icon: ImageVector? = null, val selected: Boolean = false, val subtitle: String? = null, val action: () -> Unit)

/** Auswahlmenü; der Fokus beginnt beim aktuell gewählten Punkt. */
@Composable
fun MenuDialog(title: String, items: List<MenuPunkt>, onDismiss: () -> Unit, alignment: Alignment = Alignment.CenterEnd, closeOnSelect: Boolean = true) {
    val focus = remember { FocusRequester() }
    val start = remember { items.indexOfFirst { it.selected }.coerceAtLeast(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (start - 2).coerceAtLeast(0))
    LimoDialog(onDismiss, 380.dp, alignment) {
        Text(title, Modifier.padding(start = 14.dp, bottom = 12.dp), style = Typo.Abschnitt, maxLines = 2)
        LazyColumn(state = list, contentPadding = PaddingValues(3.dp), verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.heightIn(max = 380.dp)) {
            itemsIndexed(items) { index, item ->
                Listeneintrag(
                    item.title, { if (closeOnSelect) onDismiss(); item.action() },
                    if (index == start) Modifier.focusRequester(focus) else Modifier, item.subtitle, item.icon,
                ) { if (item.selected) Icon(Icons.Rounded.Check, stringResource(R.string.ausgewaehlt), Modifier.size(20.dp), tint = Farben.Limo) }
            }
        }
    }
    FokusStart(focus)
}

@Composable
fun BestaetigungDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LimoDialog(onDismiss) {
        Text(title, style = Typo.Titel)
        Text(text, Modifier.padding(top = 8.dp, bottom = 20.dp), style = Typo.Text, color = Farben.TextLeise)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LimoKnopf(confirm, { onDismiss(); onConfirm() })
            LimoKnopf(stringResource(R.string.abbrechen), onDismiss, Modifier.focusRequester(focus))
        }
    }
    FokusStart(focus)
}

/** Texteingabe mit der Bildschirmtastatur der Box. */
@Composable
fun EingabeDialog(
    title: String,
    initial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    hint: String = "",
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    LimoDialog(onDismiss, 560.dp, Alignment.TopCenter) {
        Text(title, style = Typo.Abschnitt)
        if (hint.isNotEmpty()) Text(hint, Modifier.padding(top = 4.dp), style = Typo.Klein, color = Farben.TextLeise)
        BasicTextField(
            value, { value = it },
            Modifier.padding(vertical = 16.dp).fillMaxWidth().focusRequester(focus)
                // Auf der Fernbedienung führt „Runter" aus dem Feld zu den Knöpfen.
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && event.type == KeyEventType.KeyDown) manager.moveFocus(FocusDirection.Down) else false
                }
                .border(2.dp, Farben.Limo, RoundedCornerShape(8.dp)).background(Farben.FlaecheHoch, RoundedCornerShape(8.dp)).padding(14.dp),
            textStyle = Typo.Eintrag, singleLine = true, cursorBrush = SolidColor(Farben.Limo),
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { onDismiss(); onSave(value.text.trim()) }),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LimoKnopf(stringResource(R.string.uebernehmen), { onDismiss(); onSave(value.text.trim()) }, primary = true)
            LimoKnopf(stringResource(R.string.abbrechen), onDismiss)
        }
    }
    FokusStart(focus)
}

/** Vierstellige PIN über Ziffernblock oder Zifferntasten der Fernbedienung. */
@Composable
fun PinDialog(title: String, onPin: suspend (String) -> String?, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    fun type(digit: Char) {
        if (busy || pin.length >= 4) return
        error = null
        pin += digit
        if (pin.length == 4) {
            busy = true
            scope.launch { error = onPin(pin); pin = ""; busy = false }
        }
    }
    LimoDialog(onDismiss, 320.dp) {
        Column(
            Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                val digit = ziffer(event.nativeKeyEvent.keyCode)
                if (digit != null && event.type == KeyEventType.KeyDown) type('0' + digit)
                digit != null
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = Typo.Abschnitt)
            Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(4) { Box(Modifier.size(14.dp).clip(CircleShape).background(if (it < pin.length) Farben.Limo else Farben.FlaecheFokus)) }
            }
            Text(error.orEmpty(), Modifier.heightIn(min = 20.dp), style = Typo.Klein, color = Farben.Live)
            listOf("123", "456", "789", "⌫0").forEach { row ->
                Row(Modifier.padding(top = 6.dp).width(204.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { c ->
                        Fokusflaeche(
                            { if (c == '⌫') pin = pin.dropLast(1) else type(c) },
                            Modifier.size(64.dp, 44.dp).then(if (c == '5') Modifier.focusRequester(focus) else Modifier), color = Farben.FlaecheHoch,
                        ) { Text("$c", Modifier.align(Alignment.Center), style = Typo.Abschnitt) }
                    }
                }
            }
        }
    }
    FokusStart(focus)
}

/** Ziffer zu einer Taste, auch vom Ziffernblock. */
fun ziffer(keyCode: Int): Int? = when (keyCode) {
    in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> keyCode - android.view.KeyEvent.KEYCODE_0
    in android.view.KeyEvent.KEYCODE_NUMPAD_0..android.view.KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - android.view.KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}
