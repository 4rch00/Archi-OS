package com.nuvio.app.features.addons

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioSurfaceCard
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Says which add-ons do the same job. Nothing is shown when none do. */
@Composable
internal fun AddonOverlapCard(addons: List<ManagedAddon>) {
    val overlaps = remember(addons) { addons.overlaps() }
    if (overlaps.isEmpty()) return
    NuvioSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(Res.string.addon_overlap_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(tr("The same row from two add-ons is shown only once on the start page. Both add-ons stay on."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            overlaps.forEach { overlap ->
                val names = overlap.names.joinToString(", ")
                Text(
                    when (overlap.kind) {
                        AddonOverlap.Kind.TWICE -> stringResource(Res.string.addon_overlap_twice, names, overlap.count.toString())
                        AddonOverlap.Kind.CATALOGS -> stringResource(Res.string.addon_overlap_catalogs, names, overlap.count.toString())
                        AddonOverlap.Kind.DETAILS -> stringResource(Res.string.addon_overlap_details, names)
                        AddonOverlap.Kind.SUBTITLES -> stringResource(Res.string.addon_overlap_subtitles, names)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
