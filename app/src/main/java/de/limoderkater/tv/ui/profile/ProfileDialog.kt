package de.limoderkater.tv.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import de.limoderkater.tv.R
import de.limoderkater.tv.ui.AppUiState
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.ProfilBild
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.LimoDialog
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Typo

/** Profilwechsel; Anlegen und Bearbeiten liegt in den Einstellungen. */
@Composable
fun ProfileDialog(app: AppViewModel, state: AppUiState, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LimoDialog(onDismiss, 640.dp) {
        Text(stringResource(R.string.wer_schaut), style = Typo.Titel)
        Text(stringResource(R.string.profile_hinweis), Modifier.padding(top = 4.dp, bottom = 20.dp), style = Typo.Klein, color = Farben.TextLeise)
        state.profiles.chunked(4).forEach { row ->
            Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { profile ->
                    val active = profile.id == state.profile?.id
                    Fokusflaeche({ onDismiss(); app.switchProfile(profile) {} }, Modifier.width(136.dp).then(if (active) Modifier.focusRequester(focus) else Modifier), color = Farben.FlaecheHoch) {
                        Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            ProfilBild(profile, 68)
                            Text(profile.name, Modifier.padding(top = 10.dp), style = Typo.Eintrag, color = if (active) Farben.Limo else Farben.Text, maxLines = 1)
                            Text(stringResource(if (profile.isKids) R.string.kinderprofil else R.string.profil), style = Typo.Klein, color = Farben.TextLeise)
                        }
                    }
                }
            }
        }
    }
    FokusStart(focus)
}
