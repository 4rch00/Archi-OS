package com.nuvio.app.features.streams

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.poor_copies_hide
import nuvio.composeapp.generated.resources.poor_copies_show
import org.jetbrains.compose.resources.stringResource

private val filmedMark = Regex(
    "(?<![a-z0-9])(hd-?cam|cam-?rip|hd-?ts|telesync|hd-?tc|telecine|dvd-?scr|screener|pre-?dvd|workprint)(?![a-z0-9])",
    RegexOption.IGNORE_CASE,
)

/** Capitals only, and never a file ending: "movie.ts" is an ordinary file, and "Cam" is also a film. */
private val shortMark = Regex("(?<![A-Za-z0-9])(CAM|TS|TC)(?![A-Za-z0-9])")
private val properOrigin = Regex("blu-?ray|b[dr]-?rip|web-?dl|web-?rip|remux|hdtv|dvd-?rip|\\bweb\\b", RegexOption.IGNORE_CASE)

/** Filmed in the cinema or an unfinished copy. */
internal fun isPoorCopy(text: String): Boolean =
    filmedMark.containsMatchIn(text) || (shortMark.containsMatchIn(text) && !properOrigin.containsMatchIn(text))

internal fun StreamItem.isPoorCopy(): Boolean =
    isPoorCopy("${name.orEmpty()} ${description.orEmpty()} ${behaviorHints.filename.orEmpty()}")

/** The groups without the poor copies, and how many were left out. Where there is nothing else, they stay. */
internal fun withoutPoorCopies(groups: List<AddonStreamGroup>): Pair<List<AddonStreamGroup>, Int> {
    val total = groups.sumOf { it.streams.size }
    val good = groups.map { group -> group.copy(streams = group.streams.filterNot(StreamItem::isPoorCopy)) }
    val left = good.sumOf { it.streams.size }
    return if (left == 0 || left == total) groups to 0 else good to total - left
}

@Composable
internal fun PoorCopiesRow(count: Int, shown: Boolean, onToggle: () -> Unit) {
    TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (shown) stringResource(Res.string.poor_copies_hide) else stringResource(Res.string.poor_copies_show, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textSecondary,
        )
    }
}
