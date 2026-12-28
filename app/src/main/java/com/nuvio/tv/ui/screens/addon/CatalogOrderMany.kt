package com.nuvio.tv.ui.screens.addon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Catalogs taken out of the app altogether: not on Home, not in the search, not as a category. */
@HiltViewModel
class RemovedCatalogsViewModel @Inject constructor(private val preferences: AddonPreferences) : ViewModel() {
    val removed: StateFlow<Map<String, String>> = preferences.removedCatalogs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun remove(items: List<CatalogOrderItem>) = change { it + items.associate { item -> item.key to "${item.catalogName} · ${item.addonName}" } }
    fun restore(key: String) = change { it - key }

    private fun change(how: (Map<String, String>) -> Map<String, String>) {
        viewModelScope.launch { preferences.changeRemovedCatalogs(how) }
    }
}

/** Mark several rows and move, hide or remove them in one go. */
@Composable
internal fun CatalogOrderManyDialog(items: List<CatalogOrderItem>, viewModel: CatalogOrderViewModel, removed: RemovedCatalogsViewModel, onDismiss: () -> Unit) {
    var marked by remember { mutableStateOf(emptySet<String>()) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    NuvioDialog(
        onDismiss = onDismiss,
        title = tr("Mark several"),
        subtitle = tr("Hidden rows only leave the home page. Removed ones are gone from the search and the categories too."),
        width = 720.dp, usePlatformDefaultWidth = false, suppressFirstKeyUp = false, contentSpacing = 8.dp, scrollContent = true
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { viewModel.moveTogether(marked, toTop = true) }) { Text(tr("To the top")) }
            Button(onClick = { viewModel.moveTogether(marked, toTop = false) }) { Text(tr("To the end")) }
            Button(onClick = { viewModel.hide(marked); marked = emptySet() }) { Text(tr("Hide")) }
            // Only an add-on's catalogs can go; collections and rows of your own are deleted where they are made.
            Button(onClick = { removed.remove(items.filter { it.key in marked && it.addonId.isNotEmpty() && it.liveRow == null }); marked = emptySet() }) { Text(tr("Remove")) }
        }
        items.filterNot { it.isPinnedToTop }.forEachIndexed { index, item ->
            SettingsToggleRow(
                title = item.catalogName,
                subtitle = if (item.isDisabled) item.addonName + " · " + tr("Hidden") else item.addonName,
                checked = item.key in marked,
                onToggle = { marked = if (item.key in marked) marked - item.key else marked + item.key },
                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier
            )
        }
    }
}

/** The way back for removed catalogs. */
@Composable
internal fun RemovedCatalogsDialog(viewModel: RemovedCatalogsViewModel, removed: Map<String, String>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    NuvioDialog(onDismiss = onDismiss, title = tr("Removed catalogs"), subtitle = tr("Press OK to bring one back."), width = 640.dp, suppressFirstKeyUp = false, contentSpacing = 8.dp, scrollContent = true) {
        removed.entries.forEachIndexed { index, (key, name) ->
            SettingsToggleRow(title = name, subtitle = null, checked = false, onToggle = { viewModel.restore(key) }, modifier = if (index == 0) Modifier.focusRequester(first) else Modifier)
        }
    }
}
