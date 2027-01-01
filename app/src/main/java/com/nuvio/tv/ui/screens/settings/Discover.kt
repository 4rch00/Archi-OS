package com.nuvio.tv.ui.screens.settings

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Explore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.ui.components.NuvioDialog

/** One thing to get to know: a few short steps, and the page it is about. */
private class Tour(val id: String, val title: String, val steps: List<String>, val page: SettingsCategory?, val new: Boolean)

private val tours = listOf(
    Tour("home", "Set up your home page", listOf("Every add-on brings its own rows for the home page. In the list there is one line for each add-on.", "Open a line to switch single rows, or switch the whole add-on with one press.", "Move to the top what you like most. It looks the same on all your devices."), SettingsCategory.CONTENT_DISCOVERY, new = true),
    Tour("live", "Add Live TV", listOf("You need the access from your provider: an address of a playlist, or server, name and password.", "Enter it under Live TV. On a TV the phone can type for you: scan the code.", "Every access gets a place of its own in the channel list. Hold a channel to make it a favorite."), SettingsCategory.LIVE_TV, new = true),
    Tour("franchise", "Films in the right order", listOf("Marvel, Star Wars and many more stand in one row, in the order of the story or of their release.", "What you have seen has a tick, so you always know what comes next.", "Something is missing? Type its name, and the app puts a row of your own together."), SettingsCategory.CONTENT_DISCOVERY, new = true),
    Tour("wishes", "Ask for a film", listOf("Is your server connected with Seerr, you can ask for films and series that are missing.", "Open a title and press \"Request\". The sign on it says how far it is.", "As soon as it has arrived, it says \"Available now\"."), SettingsCategory.INTEGRATION, new = false),
    Tour("games", "Play together", listOf("Open Games and choose one. A code appears on the screen.", "Everybody scans it with the phone, and that is all: no app, no account. Only the Wi-Fi has to be the same.", "In the quiz you choose voices, themes and how mean the host may be."), null, new = true),
    Tour("everybody", "One setup for everybody", listOf("Set up the main profile the way you like it.", "Then press \"Use my setup for everybody\" and choose who gets it.", "Sign-ins, favorites and what somebody watched stay with everyone."), SettingsCategory.RECOMMENDED, new = true),
    Tour("look", "Your own look", listOf("Choose a color and the size of the posters.", "Every profile has its own look, and it comes along to your other devices."), SettingsCategory.APPEARANCE, new = false),
    Tour("remote", "The phone as remote control", listOf("Open \"Phone as remote\" and scan the code once.", "Arrows, volume and playback are on the phone then, and you can write there too."), SettingsCategory.ABOUT, new = false),
)

/** What the app can do, explained in a few words each. Nobody is ever asked to look at it. */
@Composable
internal fun DiscoverCard(onPage: (SettingsCategory) -> Unit) {
    val store = LocalContext.current.getSharedPreferences("discover", Context.MODE_PRIVATE)
    var shown by remember { mutableStateOf(false) }
    SettingsGroupCard {
        SettingsActionRow(title = tr("Get to know the app"), subtitle = tr("Short explanations, and straight to the right place."), onClick = { shown = true }, leadingIcon = Icons.Default.Explore)
    }
    if (!shown) return
    var seen by remember { mutableStateOf(store.getStringSet("seen", null).orEmpty().toSet()) }
    var open by remember { mutableStateOf<Tour?>(null) }
    var step by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    val tour = open
    LaunchedEffect(tour, step) { runCatching { first.requestFocus() } }
    if (tour == null) {
        val order = remember { tours.sortedBy { if (it.id in seen) 2 else if (it.new) 0 else 1 } }
        NuvioDialog(onDismiss = { shown = false }, title = tr("Get to know the app"), width = 620.dp, contentSpacing = 8.dp, scrollContent = true) {
            order.forEachIndexed { i, t ->
                SettingsActionRow(
                    title = tr(t.title), subtitle = null, value = if (t.new && t.id !in seen) tr("New here") else null,
                    onClick = { open = t; step = 0 }, trailingIcon = if (t.id in seen) Icons.Default.Check else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    modifier = if (i == 0) Modifier.focusRequester(first) else Modifier
                )
            }
        }
        return
    }
    val last = step == tour.steps.lastIndex
    val page = tour.page?.takeIf { it != SettingsCategory.RECOMMENDED }
    NuvioDialog(onDismiss = { if (step > 0) step-- else open = null }, title = tr(tour.title), subtitle = tr(tour.steps[step]), width = 620.dp, contentSpacing = 8.dp) {
        SettingsActionRow(
            title = tr(if (!last) "Next" else if (page != null) tr("Take me there") else "Understood"), subtitle = tr("Step {0} of {1}", step + 1, tour.steps.size),
            onClick = {
                if (!last) step++ else {
                    seen = seen + tour.id
                    store.edit().putStringSet("seen", seen).apply()
                    open = null
                    if (page != null) {
                        shown = false
                        onPage(page)
                    }
                }
            },
            modifier = Modifier.focusRequester(first)
        )
    }
}
