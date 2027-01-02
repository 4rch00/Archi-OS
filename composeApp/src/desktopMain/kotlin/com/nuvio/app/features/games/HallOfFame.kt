package com.nuvio.app.features.games

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** "1,234,567" the way it is written here. */
private fun Long.dotted() = toString().reversed().chunked(3).joinToString(".").reversed()

/** The best players of one game, from every device of the account; nothing while nobody has played it yet. */
@Composable
internal fun Standings(book: PlayerBook, game: String, count: Int, size: Int, modifier: Modifier = Modifier) {
    val best = remember(game, count, book.changes) { book.top(game, count) }
    if (best.isEmpty()) return
    Column(modifier.background(Color(0x99101014), RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ShowText("Bestenliste", size, color = Gold, weight = FontWeight.Bold)
        best.forEachIndexed { place, (who, score) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShowText("${place + 1}", size, Modifier.width((size * 1.5f).dp), color = if (place == 0) Gold else Soft, weight = FontWeight.Black)
                FaceText(who.avatar, who.name, size, Modifier.weight(1f), weight = FontWeight.Bold)
                ShowText("${score.wins} von ${score.games} gewonnen", size - 4, color = Soft, lines = 1)
                if (score.best > 0) ShowText("${score.best.dotted()} Punkte", size, color = Gold, weight = FontWeight.Bold, lines = 1)
            }
        }
    }
}

/** At the end of every game: the way to its list, and the list over everything else. */
@Composable
internal fun HallOfFame(book: PlayerBook, game: String, logo: GameLogo, onBack: () -> Unit) {
    val tall = LocalTallStage.current
    Column(
        Modifier.fillMaxSize().background(Color(0xF7101014)).padding(horizontal = if (tall) 28.dp else 64.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Logo(logo, if (tall) 300 else 360)
        Column(Modifier.weight(1f).widthIn(max = 1000.dp).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            Standings(book, game, 10, if (tall) 20 else 26, Modifier.fillMaxWidth())
        }
        Pill("Zurück", strong = true, large = true, start = true, onClick = onBack)
    }
}
