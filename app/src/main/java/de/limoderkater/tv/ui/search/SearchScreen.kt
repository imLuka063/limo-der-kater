package de.limoderkater.tv.ui.search

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dagger.hilt.android.lifecycle.HiltViewModel
import de.limoderkater.tv.R
import de.limoderkater.tv.core.Zeit
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgHit
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.components.EingabeDialog
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Hinweis
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.epg.SendungDialog
import de.limoderkater.tv.ui.home.Plakatkarte
import de.limoderkater.tv.ui.home.Reihe
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class SearchResult(
    val query: String = "", val channels: List<ChannelEntity> = emptyList(), val programs: List<EpgHit> = emptyList(),
    val movies: List<VodEntity> = emptyList(), val series: List<VodEntity> = emptyList(),
) { val empty get() = channels.isEmpty() && programs.isEmpty() && movies.isEmpty() && series.isEmpty() }

@HiltViewModel
class SearchViewModel @Inject constructor(private val catalog: CatalogRepository, private val epg: EpgRepository, private val profiles: ProfileRepository) : ViewModel() {
    val query = MutableStateFlow("")
    val result: StateFlow<SearchResult> = query.debounce(150).mapLatest { text ->
        if (text.trim().length < 2) SearchResult() else coroutineScope {
            val channels = async { catalog.searchChannels(text) }
            val movies = async { catalog.searchVod(ContentKind.MOVIE, text) }
            val series = async { catalog.searchVod(ContentKind.SERIES, text) }
            val programs = async { epg.search(text.trim(), profiles.viewer()) }
            SearchResult(text, channels.await(), programs.await(), movies.await(), series.await())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchResult())
}

@Composable
fun SearchScreen(app: AppViewModel, onPlay: () -> Unit, vm: SearchViewModel = hiltViewModel(), onDetails: (String) -> Unit) {
    val query by vm.query.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf(false) }
    var hit by remember { mutableStateOf<EpgHit?>(null) }
    val focus = remember { FocusRequester() }
    val prompt = stringResource(R.string.sprachsuche_frage)
    val noVoice = stringResource(R.string.fehler_sprachsuche)
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
        if (reply.resultCode == Activity.RESULT_OK) reply.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { vm.query.value = it }
    }
    Column(Modifier.fillMaxSize().padding(top = Mass.RandOben)) {
        Row(Modifier.fillMaxWidth().padding(end = Mass.RandSeite, start = 4.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Fokusflaeche({ input = true }, Modifier.weight(1f).height(54.dp).focusRequester(focus), color = Farben.Flaeche) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Search, null, Modifier.size(24.dp), tint = Farben.TextLeise)
                    Text(query.ifEmpty { stringResource(R.string.suche_platzhalter) }, Modifier.padding(start = 14.dp), style = Typo.Abschnitt, color = if (query.isEmpty()) Farben.TextSchwach else Farben.Text, maxLines = 1)
                }
            }
            Fokusflaeche({
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "de-DE").putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
                try { voice.launch(intent) } catch (_: ActivityNotFoundException) { app.show(noVoice) }
            }, Modifier.size(54.dp), color = Farben.Flaeche) { Icon(Icons.Rounded.Mic, stringResource(R.string.sprachsuche), Modifier.align(Alignment.Center).size(24.dp)) }
        }
        when {
            query.trim().length < 2 -> Hinweis(stringResource(R.string.suche_titel), stringResource(R.string.suche_text))
            result.query == query && result.empty -> Hinweis(stringResource(R.string.suche_leer_titel), stringResource(R.string.suche_leer_text, query))
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(bottom = 50.dp)) {
                if (result.channels.isNotEmpty()) item("sender") {
                    Reihe(R.string.sender, result.channels, { it.key }) { channel, modifier ->
                        Textkarte(channel, channel.displayName, null, modifier) { app.openChannel(channel, CatalogFilter.Category(channel.categoryKey), onPlay) }
                    }
                }
                if (result.programs.isNotEmpty()) item("sendungen") {
                    Reihe(R.string.sendungen, result.programs, { "${it.channel.key}${it.program.id}" }) { item, modifier ->
                        Textkarte(item.channel, item.program.title, "${Zeit.datum(item.program.start)} ${Zeit.uhrzeit(item.program.start)} · ${item.channel.displayName}", modifier) { hit = item }
                    }
                }
                if (result.movies.isNotEmpty()) item("filme") { Reihe(R.string.nav_filme, result.movies, { it.key }) { item, modifier -> Plakatkarte(item, modifier.width(112.dp)) { app.openVodDetails(item) { onDetails(item.key) } } } }
                if (result.series.isNotEmpty()) item("serien") { Reihe(R.string.nav_serien, result.series, { it.key }) { item, modifier -> Plakatkarte(item, modifier.width(112.dp)) { app.openVodDetails(item) { onDetails(item.key) } } } }
            }
        }
    }
    FokusStart(focus)
    if (input) EingabeDialog(stringResource(R.string.nav_suche), query, { vm.query.value = it }, { input = false }, stringResource(R.string.suche_platzhalter))
    hit?.let { SendungDialog(app, it.channel, it.program, CatalogFilter.Category(it.channel.categoryKey), onPlay) { hit = null } }
}

@Composable
private fun Textkarte(channel: ChannelEntity, title: String, subtitle: String?, modifier: Modifier, onClick: () -> Unit) {
    Fokusflaeche(onClick, modifier.width(250.dp).height(74.dp), color = Farben.Flaeche) {
        Row(Modifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Senderlogo(channel.logo, channel.displayName, Modifier.size(58.dp, 44.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Text(title, style = Typo.Eintrag, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = Typo.Klein, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
