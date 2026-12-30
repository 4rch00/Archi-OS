package com.nuvio.tv.ui.screens.addon

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonOverlap
import com.nuvio.tv.domain.model.overlaps
import com.nuvio.tv.ui.theme.NuvioTheme

/** Says which add-ons do the same job. Nothing is shown when none do; it never takes the focus. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun AddonOverlapNote(addons: List<Addon>) {
    val overlaps = remember(addons) { addons.overlaps() }
    if (overlaps.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.addon_overlap_title), style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextPrimary)
        Text(tr("The same row from two add-ons is shown only once on the start page. Both add-ons stay on."), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
        overlaps.forEach { overlap ->
            val names = overlap.names.joinToString(", ")
            Text(
                when (overlap.kind) {
                    AddonOverlap.Kind.TWICE -> stringResource(R.string.addon_overlap_twice, names, overlap.count.toString())
                    AddonOverlap.Kind.CATALOGS -> stringResource(R.string.addon_overlap_catalogs, names, overlap.count.toString())
                    AddonOverlap.Kind.DETAILS -> stringResource(R.string.addon_overlap_details, names)
                    AddonOverlap.Kind.SUBTITLES -> stringResource(R.string.addon_overlap_subtitles, names)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary,
            )
        }
    }
}
