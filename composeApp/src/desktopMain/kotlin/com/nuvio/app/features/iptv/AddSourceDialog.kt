package com.nuvio.app.features.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.AlucardAwake
import com.nuvio.app.core.ui.CoverNativeVideo
import java.io.File
import java.util.UUID
import javax.swing.JFileChooser
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One field for everything: whatever a provider sent goes in there, and the app finds the link, the login or the
 * portal in it. The single fields stay out of the way until something was found, or somebody wants to type it all.
 */
@Composable
internal fun AddSourceDialog(onDismiss: () -> Unit, onAdd: (IptvSource) -> Unit, existing: IptvSource? = null) {
    var pasted by remember { mutableStateOf("") }
    var byHand by remember { mutableStateOf(existing != null) }
    var kind by remember { mutableStateOf(existing?.kind ?: "m3u") }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url.orEmpty()) }
    var guide by remember { mutableStateOf(existing?.epgUrl.orEmpty()) }
    var username by remember { mutableStateOf(existing?.username.orEmpty()) }
    var password by remember { mutableStateOf(existing?.password.orEmpty()) }
    var note by remember { mutableStateOf<StringResource?>(null) }
    // What the text left open is asked for right below it.
    var open by remember { mutableStateOf(false) }
    val found = note == null && pasted.isNotBlank()

    // Several servers for one login: the one that answers is taken.
    var choosing by remember { mutableStateOf<PastedSource.Login?>(null) }
    androidx.compose.runtime.LaunchedEffect(choosing) {
        val login = choosing ?: return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        val best = login.answering { place ->
            kotlinx.coroutines.withTimeoutOrNull(6_000) { runCatching { com.nuvio.app.features.addons.httpGetText(place) }.getOrNull() }
        }
        if (url == login.server) url = best.server
        choosing = null
    }

    fun take(text: String) {
        pasted = text
        note = null
        open = false
        choosing = null
        when (val source = readPastedSource(text)) {
            is PastedSource.Playlist -> { kind = "m3u"; url = source.url; guide = source.guide }
            is PastedSource.Login -> { kind = "xtream"; url = source.server; username = source.user; password = source.password; guide = source.guide; if (source.others.isNotEmpty()) choosing = source }
            is PastedSource.Portal -> { kind = "stalker"; url = source.url; username = source.mac; guide = source.guide }
            // A server alone is never a playlist: its name and password are still missing. Other links mostly are one.
            is PastedSource.Link -> { kind = if (source.onlyServer) "xtream" else "m3u"; url = source.url; open = source.onlyServer }
            is PastedSource.Guide -> note = Res.string.add_source_only_guide
            is PastedSource.Manifest -> note = Res.string.add_source_is_addon
            null -> note = Res.string.add_source_nothing
        }
    }

    // People leave out the beginning, or copy a blank along with it.
    val address = url.trim().let { if ("://" in it || '.' !in it || it.any(Char::isWhitespace)) it else "http://$it" }
    val addressFits = Regex("https?://.+", RegexOption.IGNORE_CASE).matches(address) || kind == "m3u" && address.startsWith("file:", ignoreCase = true)
    val ready = choosing == null && addressFits && (byHand || found) && when (kind) {
        "xtream" -> username.isNotBlank() && password.isNotBlank()
        "stalker" -> IptvStalker.cleanMac(username) != null
        else -> true
    }

    CoverNativeVideo(covering = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A1B1F),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AlucardAwake(height = 46.dp)
                Text(stringResource(if (existing != null) Res.string.add_source_edit else Res.string.add_source_title), color = IptvText, fontSize = 20.sp)
            }
        },
        text = {
            Column(Modifier.width(500.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!byHand) {
                    Hint(Res.string.add_source_hint)
                    OutlinedTextField(
                        pasted, ::take, Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
                        placeholder = { Text(stringResource(Res.string.add_source_paste), color = IptvDim) },
                    )
                    if (pasted.isNotBlank()) Found(note, kind, address)
                    if (found) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KINDS.forEach { (key, label) -> IptvChip(stringResource(label), kind == key) { if (kind != key) { kind = key; open = key != "m3u" } } }
                        }
                        if (open) Access(kind, username, { username = it }, password) { password = it }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IptvChip(stringResource(Res.string.add_source_file), false) {
                            choosePlaylist()?.let { file ->
                                kind = "m3u"
                                url = file.toURI().toString()
                                if (name.isBlank()) name = file.nameWithoutExtension
                                byHand = true
                            }
                        }
                        IptvChip(stringResource(Res.string.add_source_by_hand), false) { byHand = true }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KINDS.forEach { (key, label) -> IptvChip(stringResource(label), kind == key) { kind = key } }
                    }
                    Field(url, { url = it }, if (kind == "m3u") Res.string.add_source_link else Res.string.add_source_server, wrong = url.isNotBlank() && !addressFits)
                    Access(kind, username, { username = it }, password) { password = it }
                    Field(guide, { guide = it }, Res.string.add_source_guide)
                }
                if (byHand || found) Field(name, { name = it }, Res.string.add_source_name)
                Hint(Res.string.add_source_private)
            }
        },
        confirmButton = {
            Button(
                enabled = ready,
                onClick = {
                    onAdd(
                        IptvSource(
                            existing?.id ?: UUID.randomUUID().toString(),
                            name.trim().ifBlank { siteOf(address) },
                            address, guide.trim(), kind,
                            when (kind) { "stalker" -> IptvStalker.cleanMac(username).orEmpty(); "xtream" -> username.trim(); else -> "" },
                            if (kind == "xtream") password else "",
                        ),
                    )
                },
            ) { Text(stringResource(if (existing != null) Res.string.action_save else Res.string.add_source_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

private val KINDS = listOf("m3u" to Res.string.add_source_kind_m3u, "xtream" to Res.string.add_source_kind_xtream, "stalker" to Res.string.add_source_kind_stalker)

/** The name of the site alone: the rest of a link may hold somebody's login. */
private fun siteOf(address: String): String =
    address.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':').removePrefix("www.").ifBlank { "M3U" }

/** What the app read out of the text, or what is wrong with it. */
@Composable
private fun Found(note: StringResource?, kind: String, address: String) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x14FFFFFF)).padding(horizontal = 14.dp, vertical = 10.dp),
) {
    if (note != null) {
        Text(stringResource(note), fontSize = 13.sp, color = IptvText)
    } else {
        Text("✓  " + stringResource(KINDS.first { it.first == kind }.second), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = IptvText)
        Text(siteOf(address), fontSize = 12.sp, color = IptvMuted, maxLines = 1)
    }
}

@Composable
private fun Hint(text: StringResource) = Text(stringResource(text), fontSize = 12.5.sp, lineHeight = 17.sp, color = IptvDim)

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: StringResource, example: String? = null, wrong: Boolean = false, secret: Boolean = false) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), singleLine = true, isError = wrong,
    label = { Text(stringResource(label)) }, placeholder = example?.let { { Text(it) } },
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
)

/** Name and password, or the number of the box, as the kind of source needs it. */
@Composable
private fun Access(kind: String, user: String, onUser: (String) -> Unit, password: String, onPassword: (String) -> Unit) {
    when (kind) {
        "stalker" -> Field(user, onUser, Res.string.add_source_mac, example = "00:1A:79:00:00:00", wrong = user.isNotBlank() && IptvStalker.cleanMac(user) == null)
        "xtream" -> {
            Field(user, onUser, Res.string.add_source_user)
            Field(password, onPassword, Res.string.add_source_password, secret = true)
        }
    }
}

private fun choosePlaylist(): File? {
    val chooser = JFileChooser().apply {
        fileFilter = object : javax.swing.filechooser.FileFilter() {
            override fun accept(file: File) = file.isDirectory || file.extension.lowercase() in setOf("m3u", "m3u8")
            override fun getDescription() = "M3U (*.m3u, *.m3u8)"
        }
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}
