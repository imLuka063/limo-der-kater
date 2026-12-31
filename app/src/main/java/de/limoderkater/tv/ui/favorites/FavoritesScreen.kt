package de.limoderkater.tv.ui.favorites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import dagger.hilt.android.lifecycle.HiltViewModel
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.db.VodSort
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Hinweis
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.home.Plakatkarte
import de.limoderkater.tv.ui.home.Reihe
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FavoritesState(val channels: List<ChannelEntity>, val movies: List<VodEntity>, val series: List<VodEntity>) {
    val empty get() = channels.isEmpty() && movies.isEmpty() && series.isEmpty()
}

@HiltViewModel
class FavoritesViewModel @Inject constructor(catalog: CatalogRepository, private val profiles: ProfileRepository) : ViewModel() {
    val state: StateFlow<FavoritesState?> = combine(
        catalog.observeChannels(CatalogFilter.Favorites, 500),
        catalog.observeVodList(ContentKind.MOVIE, CatalogFilter.Favorites, VodSort.STANDARD, 500),
        catalog.observeVodList(ContentKind.SERIES, CatalogFilter.Favorites, VodSort.STANDARD, 500),
    ) { channels, movies, series -> FavoritesState(channels, movies, series) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun move(key: String, kind: ContentKind, delta: Int) = viewModelScope.launch { profiles.moveFavorite(key, kind, delta) }
    fun remove(key: String, kind: ContentKind) = viewModelScope.launch { profiles.toggleFavorite(key, kind) }
}

@Composable
fun FavoritesScreen(app: AppViewModel, onPlay: () -> Unit, vm: FavoritesViewModel = hiltViewModel(), onDetails: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val start = remember { FocusRequester() }
    var menu by remember { mutableStateOf<Triple<String, ContentKind, String>?>(null) }
    val data = state ?: return
    Column(Modifier.fillMaxSize().padding(top = Mass.RandOben)) {
        Text(stringResource(R.string.nav_favoriten), Modifier.padding(start = 4.dp, bottom = 16.dp), style = Typo.Titel)
        if (data.empty) Hinweis(stringResource(R.string.keine_favoriten_titel), stringResource(R.string.keine_favoriten_text))
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(22.dp), contentPadding = PaddingValues(bottom = 50.dp)) {
            if (data.channels.isNotEmpty()) item("sender") {
                Reihe(R.string.sender, data.channels, { it.key }, start) { channel, modifier ->
                    Fokusflaeche({ app.openChannel(channel, CatalogFilter.Favorites, onPlay) }, modifier.width(212.dp).height(74.dp), { menu = Triple(channel.key, ContentKind.LIVE, channel.displayName) }, color = Farben.Flaeche) {
                        Row(Modifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Senderlogo(channel.logo, channel.displayName, Modifier.size(62.dp, 48.dp))
                            Text(channel.displayName, Modifier.padding(start = 12.dp), style = Typo.Eintrag, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (data.movies.isNotEmpty()) item("filme") {
                Reihe(R.string.nav_filme, data.movies, { it.key }, start.takeIf { data.channels.isEmpty() }) { item, modifier ->
                    Plakatkarte(item, modifier.width(112.dp), { menu = Triple(item.key, item.kind, item.title) }) { onDetails(item.key) }
                }
            }
            if (data.series.isNotEmpty()) item("serien") {
                Reihe(R.string.nav_serien, data.series, { it.key }, start.takeIf { data.channels.isEmpty() && data.movies.isEmpty() }) { item, modifier ->
                    Plakatkarte(item, modifier.width(112.dp), { menu = Triple(item.key, item.kind, item.title) }) { onDetails(item.key) }
                }
            }
        }
    }
    FokusStart(start, data.empty, enabled = !data.empty)
    menu?.let { (key, kind, title) ->
        MenuDialog(
            title,
            listOf(
                MenuPunkt(stringResource(R.string.nach_vorn)) { vm.move(key, kind, -1) },
                MenuPunkt(stringResource(R.string.nach_hinten)) { vm.move(key, kind, 1) },
                MenuPunkt(stringResource(R.string.favorit_entfernen)) { vm.remove(key, kind) },
            ),
            { menu = null },
        )
    }
}
