package com.nuvio.tv.music

import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import com.nuvio.tv.R

/** The kinds of server a person can connect to Music. */
internal enum class StageServerKind(val brand: String) {
    NAVIDROME("Navidrome"),
    EMBY("Emby"),
    JELLYFIN("Jellyfin"),
    WEBDAV("WebDAV")
}

internal data class StageServer(val kind: StageServerKind, val host: String)

private fun hostOf(address: String): String =
    runCatching { Uri.parse(address.trim()).host }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: address.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')

/** The servers that are connected right now. The Servers tab only exists when this is not empty. */
@Composable
internal fun rememberConnectedServers(): List<StageServer> {
    val navidrome by MusicNavidrome.config.collectAsState()
    val emby by MusicEmby.config.collectAsState()
    val webDav by MusicWebDav.config.collectAsState()
    return remember(navidrome, emby, webDav) {
        buildList {
            if (navidrome.configured) add(StageServer(StageServerKind.NAVIDROME, hostOf(navidrome.url)))
            if (emby.configured) {
                add(
                    StageServer(
                        if (emby.isJellyfin) StageServerKind.JELLYFIN else StageServerKind.EMBY,
                        hostOf(emby.server)
                    )
                )
            }
            if (webDav.configured) add(StageServer(StageServerKind.WEBDAV, hostOf(webDav.url)))
        }
    }
}

/**
 * Servers: the libraries you connected (Navidrome, Emby or Jellyfin, WebDAV). Each one is a big
 * card that opens its own library browser.
 */
@Composable
internal fun MusicServersScreen(
    servers: List<StageServer>,
    onOpen: (StageServerKind) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier
) {
    var washSeed by remember { mutableStateOf<String?>(servers.firstOrNull()?.kind?.brand) }
    StageWashEffect(servers) { washSeed }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .stageFadeMask(top = 14.mpx),
        contentPadding = PaddingValues(top = 26.mpx, bottom = 80.mpx)
    ) {
        item(key = "servers-header") {
            StagePageHeader(
                title = stringResource(R.string.music_tab_servers),
                subtitle = stringResource(R.string.music_stage_servers_sub)
            )
        }
        item(key = "servers-cards") {
            Column(Modifier.padding(bottom = 20.mpx)) {
                StageCardsRow(topPadding = 30.mpx, bottomPadding = 30.mpx, bleed = 48.mpx, centered = true) {
                    items(servers.size, key = { servers[it].kind.name }) { index ->
                        val server = servers[index]
                        StageServerCard(
                            server = server,
                            onFocus = { washSeed = server.kind.brand },
                            onClick = { onOpen(server.kind) }
                        )
                    }
                }
            }
        }
        item(key = "servers-manage") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = StageFrameX + 4.mpx, end = StageFrameX, top = 6.mpx)
            ) {
                StageButton(
                    label = stringResource(R.string.music_stage_servers_manage),
                    icon = Icons.Default.Power,
                    onClick = onManage
                )
            }
        }
    }
}

/** A server card: its name and address on a tinted gradient, with a big monogram tile. */
@Composable
private fun StageServerCard(
    server: StageServer,
    onFocus: () -> Unit,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "stageServerScale")
    val (first, second) = musicAuroraColors(server.kind.brand)
    val shape = RoundedCornerShape(22.mpx)
    Box(
        Modifier
            .width(640.mpx)
            .height(290.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .clickable(onClick = onClick)
            .stageFocusRing(focused, 22.mpx)
            .clip(shape)
            .background(Brush.linearGradient(listOf(first.copy(alpha = 0.92f), second.copy(alpha = 0.78f))))
    ) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = 30.mpx, y = (-30).mpx)
                .size(300.mpx)
                .graphicsLayer { rotationZ = 8f }
                .clip(RoundedCornerShape(24.mpx))
                .background(Color.White.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = server.kind.brand.first().toString(),
                color = Color.White.copy(alpha = 0.9f),
                fontFamily = MusicDisplay,
                fontSize = 150.msp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 40.mpx, top = 40.mpx)
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 32.mpx, bottom = 28.mpx, end = 180.mpx)
        ) {
            Text(
                text = server.kind.brand,
                color = Color.White,
                fontFamily = MusicDisplay,
                fontSize = 44.msp,
                lineHeight = 46.msp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Spacer(Modifier.height(10.mpx))
            Text(
                text = server.host,
                color = Color.White.copy(alpha = 0.86f),
                fontSize = 25.msp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.music_stage_servers_open),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 25.msp,
                maxLines = 1
            )
        }
    }
}
