package com.nuvio.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.seerr.SeerrStorage

/** One thing to get to know: a few short steps, and the page it is about. */
private class Tour(val id: String, val title: String, val steps: List<String>, val page: SettingsPage?, val new: Boolean)

private val tours = listOf(
    Tour("home", "Set up your home page", listOf("Every add-on brings its own rows for the home page. In the list there is one line for each add-on.", "Open a line to switch single rows, or switch the whole add-on with one press.", "Move to the top what you like most. It looks the same on all your devices."), SettingsPage.Homescreen, new = true),
    Tour("live", "Add Live TV", listOf("You need the access from your provider: an address of a playlist, or server, name and password.", "Enter it under Live TV. On a TV the phone can type for you: scan the code.", "Every access gets a place of its own in the channel list. Hold a channel to make it a favorite."), null, new = true),
    Tour("franchise", "Films in the right order", listOf("Marvel, Star Wars and many more stand in one row, in the order of the story or of their release.", "What you have seen has a tick, so you always know what comes next.", "Something is missing? Type its name, and the app puts a row of your own together."), SettingsPage.Homescreen, new = true),
    Tour("wishes", "Ask for a film", listOf("Is your server connected with Seerr, you can ask for films and series that are missing.", "Open a title and press \"Request\". The sign on it says how far it is.", "As soon as it has arrived, it says \"Available now\"."), SettingsPage.Integrations, new = false),
    Tour("games", "Play together", listOf("Open Games and choose one. A code appears on the screen.", "Everybody scans it with the phone, and that is all: no app, no account. Only the Wi-Fi has to be the same.", "In the quiz you choose voices, themes and how mean the host may be."), null, new = true),
    Tour("everybody", "One setup for everybody", listOf("Set up the main profile the way you like it.", "Then press \"Use my setup for everybody\" and choose who gets it.", "Sign-ins, favorites and what somebody watched stay with everyone."), SettingsPage.Root, new = true),
    Tour("look", "Your own look", listOf("Choose a color and the size of the posters.", "Every profile has its own look, and it comes along to your other devices."), SettingsPage.Appearance, new = false),
    Tour("remote", "The phone as remote control", listOf("Open \"Phone as remote\" and scan the code once.", "Arrows, volume and playback are on the phone then, and you can write there too."), null, new = false),
)

private const val SEEN = "discover_seen"

/** What the app can do, explained in a few words each. Nobody is ever asked to look at it. */
@Composable
internal fun DiscoverDialog(onPage: (SettingsPage) -> Unit, onDismiss: () -> Unit) {
    var seen by remember { mutableStateOf(SeerrStorage.loadShared(SEEN).orEmpty().split(',').toSet()) }
    var open by remember { mutableStateOf<Tour?>(null) }
    var step by remember { mutableIntStateOf(0) }
    val tour = open
    fun finish(tour: Tour) {
        seen = seen + tour.id
        SeerrStorage.saveShared(SEEN, seen.filter { it.isNotEmpty() }.joinToString(","))
    }
    if (tour == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(tr("Get to know the app")) },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    // What is new and not known yet stands at the top.
                    tours.sortedBy { if (it.id in seen) 2 else if (it.new) 0 else 1 }.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().clickable { open = t; step = 0 }.padding(vertical = 13.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(tr(t.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (t.id in seen) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            else if (t.new) Text(tr("New here"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } },
        )
        return
    }
    val last = step == tour.steps.lastIndex
    AlertDialog(
        onDismissRequest = { open = null },
        title = { Text(tr(tour.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("Step {0} of {1}", step + 1, tour.steps.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr(tour.steps[step]), style = MaterialTheme.typography.bodyLarge)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!last) step++ else {
                    finish(tour)
                    open = null
                    tour.page?.takeIf { it != SettingsPage.Root }?.let { onDismiss(); onPage(it) }
                }
            }) { Text(tr(if (!last) "Next" else if (tour.page != null && tour.page != SettingsPage.Root) tr("Take me there") else "Understood")) }
        },
        dismissButton = { TextButton(onClick = { if (step > 0) step-- else open = null }) { Text(tr("Back")) } },
    )
}
