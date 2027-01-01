package com.nuvio.tv.mytv

import com.nuvio.tv.core.i18n.tr
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.ui.okTapOrHold
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Something this television can show: its own reception, a device on HDMI, or an installed app. */
internal class TvTile(
    val id: String,
    val name: String,
    val detail: String?,
    val icon: ImageVector?,
    val picture: Drawable?,
    /** A wide app banner fills the tile; an icon sits in it. */
    val wide: Boolean,
    val open: Intent,
)

internal class MyTvContent(val inputs: List<TvTile>, val apps: List<TvTile>)

internal object MyTv {
    /** Reads what the system lists. Nothing is switched or started here. */
    fun read(context: Context): MyTvContent = MyTvContent(inputs(context), apps(context))

    private fun inputs(context: Context): List<TvTile> {
        val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
        val all = runCatching { manager.tvInputList }.getOrNull().orEmpty().filterNot { runCatching { it.isHidden(context) }.getOrDefault(false) }
        val tuner = all.firstOrNull { it.type == TvInputInfo.TYPE_TUNER && it.serviceInfo?.packageName != context.packageName }
        val plugs = all.filter { it.isPassthroughInput }
            // A device behind an HDMI plug is listed beside the plug itself; the device says more.
            .let { list -> val parents = list.mapNotNull { it.parentId }.toSet(); list.filterNot { it.id in parents } }
        return listOfNotNull(
            tuner?.let {
                TvTile("tuner", "TV", "Antenna, cable or satellite", Icons.Default.LiveTv, null, false, Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI))
            },
        ) + plugs.map { input ->
            val label = runCatching { input.loadCustomLabel(context)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: runCatching { input.loadLabel(context)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Input"
            val connected = runCatching { manager.getInputState(input.id) }.getOrNull().let { it != null && it != TvInputManager.INPUT_STATE_DISCONNECTED }
            TvTile(
                "input:" + input.id, label, if (connected) "Connected" else tr("Nothing connected or switched off"), Icons.Default.Input, null, false,
                Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(input.id)),
            )
        }
    }

    private fun apps(context: Context): List<TvTile> {
        val packages = context.packageManager
        return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).flatMap { category ->
            runCatching { packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0) }.getOrNull().orEmpty().map { category to it }
        }.distinctBy { it.second.activityInfo.packageName }
            .filter { it.second.activityInfo.packageName != context.packageName }
            .mapNotNull { (category, found) ->
                val info = found.activityInfo
                val banner = runCatching { info.loadBanner(packages) ?: info.applicationInfo.loadBanner(packages) }.getOrNull()
                TvTile(
                    "app:" + info.packageName, found.loadLabel(packages).toString(), null, null,
                    banner ?: runCatching { found.loadIcon(packages) }.getOrNull(), banner != null,
                    Intent(Intent.ACTION_MAIN).addCategory(category).setClassName(info.packageName, info.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                )
            }.sortedBy { it.name.lowercase() }
    }

    private fun store(context: Context) = context.getSharedPreferences("archi_my_tv", Context.MODE_PRIVATE)
    fun hidden(context: Context): Set<String> = store(context).getStringSet("hidden", null).orEmpty().toSet()
    fun setHidden(context: Context, ids: Set<String>) = store(context).edit().putStringSet("hidden", ids).apply()
}

/** The television's own inputs and apps in Archi OS. OK opens one, holding OK hides it. */
@Composable
fun MyTvScreen() {
    val context = LocalContext.current
    var round by remember { mutableIntStateOf(0) }
    // Back from an app or an input: something may have been plugged in or installed.
    LifecycleResumeEffect(Unit) {
        round++
        onPauseOrDispose { }
    }
    val content by produceState<MyTvContent?>(null, round) { value = withContext(Dispatchers.IO) { MyTv.read(context) } }
    var hidden by remember { mutableStateOf(MyTv.hidden(context)) }
    var showHidden by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val now = content ?: return
    LaunchedEffect(Unit) {
        delay(150)
        runCatching { first.requestFocus() }
    }
    val inputs = now.inputs.filter { showHidden || it.id !in hidden }
    val apps = now.apps.filter { showHidden || it.id !in hidden }
    val count = (now.inputs + now.apps).count { it.id in hidden }
    fun open(tile: TvTile) {
        try {
            context.startActivity(tile.open)
        } catch (_: ActivityNotFoundException) {
            LiveTvNotice.show("This device has no app that shows ${tile.name}.")
        } catch (_: SecurityException) {
            LiveTvNotice.show("The TV doesn't let other apps open ${tile.name}. Use the input button on the remote.")
        }
    }
    fun toggle(tile: TvTile) {
        hidden = if (tile.id in hidden) hidden - tile.id else hidden + tile.id
        MyTv.setHidden(context, hidden)
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(5),
        modifier = Modifier.fillMaxSize().background(NuvioTheme.colors.Background),
        contentPadding = PaddingValues(start = 56.dp, end = 36.dp, top = 30.dp, bottom = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val wide: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
        item(key = "title", span = wide) {
            Column {
                Text("My TV", color = NuvioTheme.colors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(tr("Your TV's inputs and apps. Hold OK on one to hide it."), color = NuvioTheme.colors.TextSecondary, fontSize = 13.sp)
            }
        }
        if (inputs.isNotEmpty()) item(key = "inputs", span = wide) { Heading("Inputs") }
        items(inputs, key = { it.id }) { tile ->
            Tile(tile, tile.id in hidden, if (tile === inputs.first()) Modifier.focusRequester(first) else Modifier, { open(tile) }, { toggle(tile) })
        }
        if (now.inputs.isEmpty()) item(key = "none", span = wide) {
            Text(tr("This device reports no TV inputs. They show when Archi OS runs on the television itself."), color = NuvioTheme.colors.TextSecondary, fontSize = 13.sp)
        }
        if (apps.isNotEmpty()) item(key = "apps", span = wide) { Heading("Apps") }
        items(apps, key = { it.id }) { tile ->
            Tile(tile, tile.id in hidden, if (inputs.isEmpty() && tile === apps.first()) Modifier.focusRequester(first) else Modifier, { open(tile) }, { toggle(tile) })
        }
        if (count > 0) item(key = "hidden") {
            val tile = remember(showHidden, count) {
                TvTile("hidden", if (showHidden) "Done" else tr("Hidden ({0})", count), if (showHidden) tr("Hold OK to show one again") else null, Icons.Default.Visibility, null, false, Intent())
            }
            Tile(tile, false, Modifier, { showHidden = !showHidden }, {})
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, Modifier.padding(top = 10.dp), color = NuvioTheme.colors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Tile(tile: TvTile, off: Boolean, modifier: Modifier, onOpen: () -> Unit, onHold: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.alpha(if (off) 0.4f else 1f).onFocusChanged { focused = it.isFocused }.okTapOrHold(onOpen, onHold).clickable(onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Color(0xFF1C1C1F))
                .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color(0x22FFFFFF), shape),
            contentAlignment = Alignment.Center,
        ) {
            val picture = remember(tile) { tile.picture?.let { d -> runCatching { d.toBitmap(if (tile.wide) 320 else 144, if (tile.wide) 180 else 144).asImageBitmap() }.getOrNull() } }
            when {
                picture != null && tile.wide -> Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                picture != null -> Image(picture, null, Modifier.size(56.dp))
                tile.icon != null -> Icon(tile.icon, null, Modifier.size(40.dp), tint = Color(0xFFE6E6EA))
            }
        }
        Text(tile.name, color = NuvioTheme.colors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        tile.detail?.let { Text(it, color = NuvioTheme.colors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
