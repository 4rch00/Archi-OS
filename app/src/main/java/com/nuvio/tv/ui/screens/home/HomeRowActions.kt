package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService
import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first

/** A row shows its first titles, the whole catalogue opens with the tile at its end. */
internal const val HOME_ROW_MAX_ITEMS = 30
private const val HOME_ROW_MIN_ITEMS_FOR_ALL = 15

private val channelTypes = setOf("tv", "channel", "channels", "live", "iptv")

internal fun isChannelType(type: String): Boolean = type.trim().lowercase() in channelTypes

/** TV channels get small flat tiles with their logo instead of a film poster. */
internal fun ModernCarouselItem.isChannel(): Boolean {
    val catalog = payload as? ModernPayload.Catalog ?: return false
    return isChannelType(catalog.itemType) &&
        !catalog.itemId.startsWith("tt") &&
        !catalog.itemId.startsWith("tmdb") &&
        !catalog.itemId.startsWith("__placeholder_")
}

internal fun HeroCarouselRow.opensCatalog(): Boolean =
    !catalogId.isNullOrBlank() && !addonId.isNullOrBlank() && !apiType.isNullOrBlank() &&
        !isLoading && (hasMore || items.list.size >= HOME_ROW_MIN_ITEMS_FOR_ALL)

internal class HomeRowActions(
    val onOpenAll: (catalogId: String, addonId: String, type: String) -> Unit,
) {
    /** The row whose title was held, so its options know which row is meant. */
    var pressedRow: HeroCarouselRow? = null

    fun openAll(row: HeroCarouselRow) {
        onOpenAll(row.catalogId ?: return, row.addonId ?: return, row.apiType ?: return)
    }
}

internal val LocalHomeRowActions = staticCompositionLocalOf<HomeRowActions?> { null }

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface HomeRowEntryPoint {
    fun layoutPreferences(): LayoutPreferenceDataStore
    fun homeCatalogSync(): HomeCatalogSettingsSyncService
}

/** Hides rows of the start page and puts them on top, with the same settings as "Reorder Home Catalogs". */
internal class HomeRowEditor(private val context: Context) {
    private val entry = EntryPointAccessors.fromApplication(context.applicationContext, HomeRowEntryPoint::class.java)
    private val layout get() = entry.layoutPreferences()

    private fun HeroCarouselRow.settingsKey(): String? =
        // A Curio row stands in the settings under its own key alone.
        if (catalogId?.let { com.nuvio.tv.core.curio.isCurioHomeKey(it) } == true) catalogId else homeCatalogKey(addonId ?: return null, apiType ?: return null, catalogId ?: return null)

    suspend fun hide(row: HeroCarouselRow) {
        val key = row.settingsKey() ?: return
        layout.setDisabledHomeCatalogKeys((layout.disabledHomeCatalogKeys.first() + key).distinct())
        entry.homeCatalogSync().triggerPush()
        Toast.makeText(context, context.getString(R.string.home_row_hidden, row.title), Toast.LENGTH_LONG).show()
    }

    suspend fun moveToTop(row: HeroCarouselRow, order: List<String>) {
        val key = row.settingsKey() ?: return
        val moved = listOf(key) + (order - key)
        if (key !in order || moved == order) return
        if (layout.followAddonsOrder.first()) layout.setFollowAddonsOrder(false)
        layout.setHomeCatalogOrderKeys(moved + layout.homeCatalogOrderKeys.first().filterNot { it in moved })
        entry.homeCatalogSync().triggerPush()
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SeeAllRowTile(width: Dp, height: Dp, cornerRadius: Dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(cornerRadius)
    Card(
        onClick = onClick,
        modifier = Modifier.size(width, height),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.BackgroundCard,
        ),
        border = CardDefaults.border(
            focusedBorder = Border(border = NuvioTheme.focusRing.border(2.dp), shape = shape),
        ),
        scale = CardDefaults.scale(focusedScale = 1f),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = NuvioTheme.colors.TextPrimary,
            )
            Text(
                text = stringResource(R.string.action_see_all),
                style = MaterialTheme.typography.labelMedium,
                color = NuvioTheme.colors.TextSecondary,
            )
        }
    }
}

@Composable
internal fun HomeRowOptionsDialog(
    title: String,
    onDismiss: () -> Unit,
    onOpenAll: () -> Unit,
    onHide: () -> Unit,
    onToTop: () -> Unit,
    onArrange: () -> Unit,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    NuvioDialog(onDismiss = onDismiss, title = title) {
        RowOption(stringResource(R.string.home_row_open_all), Modifier.focusRequester(first), onOpenAll)
        RowOption(stringResource(R.string.home_row_hide), onClick = onHide)
        RowOption(stringResource(R.string.home_row_to_top), onClick = onToTop)
        RowOption(stringResource(R.string.home_row_arrange), onClick = onArrange)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun RowOption(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            contentColor = NuvioTheme.colors.TextPrimary,
        ),
    ) {
        Text(text)
    }
}
