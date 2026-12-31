package de.limoderkater.tv.ui.settings

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.ProfileEntity
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.ui.components.EingabeDialog
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.LimoDialog
import de.limoderkater.tv.ui.components.LimoKnopf
import de.limoderkater.tv.ui.components.Listeneintrag
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Schalter
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Typo

private fun ContentKind.label() = when (this) { ContentKind.MOVIE -> R.string.nav_filme; ContentKind.SERIES -> R.string.nav_serien; else -> R.string.nav_live }
private val KINDS = listOf(ContentKind.LIVE, ContentKind.MOVIE, ContentKind.SERIES)

/** Kategorien und Sender umbenennen, ausblenden, sperren, sortieren und in eigene Gruppen legen. */
@Composable
fun ManagerScreen(vm: SettingsViewModel, modifier: Modifier) {
    var kind by rememberSaveable { mutableStateOf(ContentKind.LIVE) }
    val categories by remember(kind) { vm.categories(kind) }.collectAsStateWithLifecycle(emptyList())
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<CategoryEntity?>(null) }
    var rename by remember { mutableStateOf<CategoryEntity?>(null) }
    var channelMenu by remember { mutableStateOf<ChannelEntity?>(null) }
    var channelRename by remember { mutableStateOf<ChannelEntity?>(null) }
    var grouping by remember { mutableStateOf<ChannelEntity?>(null) }
    var newGroup by remember { mutableStateOf(false) }
    val opened = categories.firstOrNull { it.key == openKey }

    Column(modifier) {
        Row(Modifier.focusGroup().padding(start = 3.dp, top = 3.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (opened == null) {
                KINDS.forEach { LimoKnopf(stringResource(it.label()), { kind = it }, primary = it == kind) }
                if (kind == ContentKind.LIVE) LimoKnopf(stringResource(R.string.gruppe_neu), { newGroup = true })
                val visible = categories.any { !it.hidden }
                LimoKnopf(stringResource(if (visible) R.string.alle_ausblenden else R.string.alle_einblenden), { vm.hideAll(categories, visible) })
            } else {
                LimoKnopf(stringResource(R.string.zurueck), { openKey = null })
                Text(opened.displayName, Modifier.padding(start = 10.dp, top = 8.dp), style = Typo.Abschnitt)
            }
        }
        androidx.activity.compose.BackHandler(opened != null) { openKey = null }
        if (opened == null) LazyColumn(contentPadding = PaddingValues(start = 3.dp, end = 3.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(categories, key = { it.key }) { category ->
                Listeneintrag(
                    category.displayName, { menu = category },
                    subtitle = if (category.isCustom) stringResource(R.string.eigene_gruppe) else category.name.takeIf { it != category.displayName },
                ) { Zustand(category.hidden, category.locked) }
            }
        } else {
            val channels = remember(opened.key) { vm.channels(opened) }.collectAsLazyPagingItems()
            LazyColumn(contentPadding = PaddingValues(start = 3.dp, end = 3.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(channels.itemCount, key = channels.itemKey { it.key }) { index ->
                    channels[index]?.let { channel ->
                        Listeneintrag(channel.displayName, { channelMenu = channel }, subtitle = channel.name.takeIf { it != channel.displayName }) { Zustand(channel.hidden, channel.locked) }
                    }
                }
            }
        }
    }

    menu?.let { category ->
        MenuDialog(
            category.displayName,
            buildList {
                if (category.kind == ContentKind.LIVE) add(MenuPunkt(stringResource(R.string.sender_verwalten)) { openKey = category.key })
                add(MenuPunkt(stringResource(if (category.hidden) R.string.einblenden else R.string.ausblenden)) { vm.update(category.copy(hidden = !category.hidden)) })
                add(MenuPunkt(stringResource(if (category.locked) R.string.entsperren else R.string.mit_pin_sperren)) { vm.update(category.copy(locked = !category.locked)) })
                add(MenuPunkt(stringResource(R.string.umbenennen)) { rename = category })
                if (!category.isCustom) {
                    add(MenuPunkt(stringResource(R.string.nach_oben)) { vm.move(categories, category, -1) })
                    add(MenuPunkt(stringResource(R.string.nach_unten)) { vm.move(categories, category, 1) })
                    add(MenuPunkt(stringResource(R.string.zehn_nach_oben)) { vm.move(categories, category, -10) })
                } else add(MenuPunkt(stringResource(R.string.gruppe_loeschen)) { vm.deleteGroup(category) })
            },
            { menu = null },
        )
    }
    channelMenu?.let { channel ->
        MenuDialog(
            channel.displayName,
            buildList {
                add(MenuPunkt(stringResource(if (channel.hidden) R.string.einblenden else R.string.ausblenden)) { vm.update(channel.copy(hidden = !channel.hidden)) })
                add(MenuPunkt(stringResource(if (channel.locked) R.string.entsperren else R.string.mit_pin_sperren)) { vm.update(channel.copy(locked = !channel.locked)) })
                add(MenuPunkt(stringResource(R.string.umbenennen)) { channelRename = channel })
                add(MenuPunkt(stringResource(R.string.zu_gruppe)) { grouping = channel })
                opened?.let { group ->
                    add(MenuPunkt(stringResource(R.string.nach_oben)) { vm.move(group, channel, -1) })
                    add(MenuPunkt(stringResource(R.string.nach_unten)) { vm.move(group, channel, 1) })
                    add(MenuPunkt(stringResource(R.string.zehn_nach_oben)) { vm.move(group, channel, -10) })
                }
            },
            { channelMenu = null },
        )
    }
    rename?.let { c -> EingabeDialog(stringResource(R.string.umbenennen), c.displayName, { vm.update(c.copy(customName = it.ifBlank { null })) }, { rename = null }, stringResource(R.string.umbenennen_hinweis)) }
    channelRename?.let { c -> EingabeDialog(stringResource(R.string.umbenennen), c.displayName, { vm.update(c.copy(customName = it.ifBlank { null })) }, { channelRename = null }, stringResource(R.string.umbenennen_hinweis)) }
    if (newGroup) EingabeDialog(stringResource(R.string.gruppe_neu), "", { vm.createGroup(it) }, { newGroup = false }, stringResource(R.string.gruppe_neu_hinweis))
    grouping?.let { channel -> GruppenDialog(channel, categories.filter { it.isCustom }, vm) { grouping = null } }
}

@Composable
private fun Zustand(hidden: Boolean, locked: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (locked) Icon(Icons.Rounded.Lock, stringResource(R.string.gesperrt), Modifier.size(18.dp), tint = Farben.TextLeise)
        if (hidden) Icon(Icons.Rounded.VisibilityOff, stringResource(R.string.ausgeblendet), Modifier.size(18.dp), tint = Farben.TextLeise)
    }
}

@Composable
private fun GruppenDialog(channel: ChannelEntity, groups: List<CategoryEntity>, vm: SettingsViewModel, close: () -> Unit) {
    var member by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(channel.key) { member = vm.groupsOf(channel).toSet() }
    val items = if (groups.isEmpty()) listOf(MenuPunkt(stringResource(R.string.keine_gruppen), subtitle = stringResource(R.string.keine_gruppen_text)) { close() })
    else groups.map { group -> MenuPunkt(group.displayName, selected = group.key in member) { val add = group.key !in member; member = if (add) member + group.key else member - group.key; vm.setGroup(group, channel, add) } }
    MenuDialog(stringResource(R.string.zu_gruppe), items, close, closeOnSelect = false)
}

/** Whitelist des Kinderprofils: Sichtbar ist nur, was hier eingeschaltet wird. */
@Composable
fun FreigabeDialog(profile: ProfileEntity, vm: SettingsViewModel, close: () -> Unit) {
    var kind by remember { mutableStateOf(ContentKind.LIVE) }
    val categories by remember(kind) { vm.categories(kind) }.collectAsStateWithLifecycle(emptyList())
    val allowed by remember(profile.id) { vm.whitelist(profile) }.collectAsStateWithLifecycle(emptySet())
    val focus = remember { FocusRequester() }
    LimoDialog(close, 600.dp) {
        Text(stringResource(R.string.kategorien_freigeben), Modifier.padding(bottom = 12.dp), style = Typo.Titel)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KINDS.forEachIndexed { i, k -> LimoKnopf(stringResource(k.label()), { kind = k }, if (i == 0) Modifier.focusRequester(focus) else Modifier, primary = k == kind) }
            LimoKnopf(stringResource(R.string.keine), { vm.allow(profile, categories.map { it.key }, false) })
        }
        LazyColumn(Modifier.padding(top = 12.dp).heightIn(max = 310.dp), contentPadding = PaddingValues(3.dp)) {
            items(categories.filter { !it.isCustom }, key = { it.key }) { category ->
                val on = category.key in allowed
                Listeneintrag(category.displayName, { vm.allow(profile, listOf(category.key), !on) }) { Schalter(on) }
            }
        }
    }
    FokusStart(focus)
}
