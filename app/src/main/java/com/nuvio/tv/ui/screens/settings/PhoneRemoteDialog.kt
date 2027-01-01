package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.remote.PhoneRemote
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The pages a phone asked for: pasting sources, and add-ons with the rows of the start page. They work
 * wherever the TV is right now, and what is done there is taken over without a question on the TV.
 */
@Composable
internal fun PhoneHub() {
    val wanted = PhoneRemote.wanted
    if ("setup" in wanted) PastePage()
    if ("home" in wanted) ArrangePage()
}

@Composable
private fun PastePage() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var server by remember { mutableStateOf<com.nuvio.tv.core.phone.PhoneSetupServer?>(null) }
    val noNetwork = androidx.compose.ui.res.stringResource(com.nuvio.tv.R.string.phone_setup_tv_no_network)
    androidx.compose.runtime.DisposableEffect(Unit) {
        val setup = dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, com.nuvio.tv.ui.components.PhoneSetupEntryPoint::class.java).phoneSetup()
        val running = com.nuvio.tv.core.phone.PhoneSetupServer.start(context, setup)
        server = running
        if (running == null) PhoneRemote.note(false, noNetwork) else PhoneRemote.opened("setup", running.url)
        onDispose { running?.stop(); PhoneRemote.opened("setup", null) }
    }
    LaunchedEffect(server) { server?.added?.collect { names -> names.lastOrNull()?.let { PhoneRemote.note(true, it) } } }
}

@Composable
private fun ArrangePage(viewModel: com.nuvio.tv.ui.screens.addon.AddonManagerViewModel = androidx.hilt.navigation.compose.hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val saved = tr("Start page and add-ons taken over")
    androidx.compose.runtime.DisposableEffect(viewModel) {
        viewModel.staysOpen = true
        onDispose { viewModel.staysOpen = false; viewModel.stopQrMode(); PhoneRemote.opened("home", null) }
    }
    LaunchedEffect(viewModel) {
        // The lists have to be there before the page shows them.
        kotlinx.coroutines.delay(700)
        viewModel.startQrMode()
    }
    LaunchedEffect(state.serverUrl) { PhoneRemote.opened("home", state.serverUrl) }
    LaunchedEffect(state.error) { state.error?.let { PhoneRemote.note(false, it) } }
    val pending = state.pendingChange
    LaunchedEffect(pending?.changeId) { if (pending != null && !pending.isApplying && !pending.awaitingTrackingConsent) { viewModel.confirmPendingChange(); PhoneRemote.note(true, saved) } }
    if (pending?.awaitingTrackingConsent == true) {
        NuvioDialog(onDismiss = viewModel::rejectPendingChange, title = tr("This add-on follows what you watch"), subtitle = pending.trackingAddonNames.orEmpty().joinToString(", ")) {
            SettingsActionRow(title = tr("Add it anyway"), subtitle = null, onClick = { viewModel.confirmPendingChange(trackingConsentGiven = true) })
            SettingsActionRow(title = tr("Do not add it"), subtitle = null, onClick = viewModel::rejectPendingChange)
        }
    }
}

/** Always there in the settings: scan it and do everything on the phone. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SettingsPhoneCode(modifier: Modifier = Modifier) {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(activity) { while (PhoneRemote.address == null) { PhoneRemote.offer(activity); kotlinx.coroutines.delay(1_500) } }
    val address = PhoneRemote.address ?: return
    val code = remember(address) { runCatching { QrCodeGenerator.generate("$address#s", 420, margin = 1) }.getOrNull() } ?: return
    Row(
        modifier.padding(start = 14.dp, top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Image(code.asImageBitmap(), contentDescription = address, modifier = Modifier.size(52.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(tr("Set up with the phone"), style = MaterialTheme.typography.labelMedium, color = NuvioTheme.colors.TextSecondary)
        }
    }
}

/** Opens the code for the phone; from then on the phone is the remote and the keyboard. */
@Composable
internal fun PhoneRemoteRow() {
    var open by remember { mutableStateOf(false) }
    val on = PhoneRemote.address != null
    SettingsActionRow(
        title = tr("Phone as remote"),
        subtitle = tr("Scan once and control 4RCHI0S with the phone. Text can be typed there too."),
        value = tr(if (on) "On" else "Off"),
        onClick = { open = true }
    )
    if (open) PhoneRemoteDialog { open = false }
}

/** The app's own keyboard, or the one of the TV. */
@Composable
internal fun OwnKeyboardRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val own = com.nuvio.tv.keyboard.TvKeyboard.isOwn(context)
    SettingsToggleRow(
        title = tr("Own keyboard"),
        subtitle = tr("Simple and without the codes of the TV's keyboard. Off uses the keyboard of the device."),
        checked = own,
        onToggle = { com.nuvio.tv.keyboard.TvKeyboard.setOwn(context, !own) }
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PhoneRemoteDialog(onDismiss: () -> Unit) {
    val activity = LocalActivity.current ?: return
    val address = PhoneRemote.address
    LaunchedEffect(Unit) { if (!PhoneRemote.isOn(activity)) PhoneRemote.setOn(activity, true) }
    NuvioDialog(onDismiss = onDismiss, title = tr("Phone as remote"), subtitle = tr("Scan the code with the phone's camera. Both have to be in the same Wi-Fi."), width = 720.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            val code = remember(address) { address?.let { runCatching { QrCodeGenerator.generate(it, 520, margin = 1) }.getOrNull() } }
            if (code != null) Image(code.asImageBitmap(), contentDescription = address, modifier = Modifier.size(230.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    tr("Arrows, OK, back, volume and playback, all on the phone."),
                    tr("When a text field is open here, just write on the phone."),
                    tr("It stays connected until you switch it off, also tomorrow. Only while 4RCHI0S is open."),
                ).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary) }
            }
        }
        SettingsActionRow(title = tr("Done"), subtitle = null, onClick = onDismiss)
        SettingsActionRow(title = tr("Switch off and disconnect all phones"), subtitle = null, onClick = { PhoneRemote.setOn(activity, false); onDismiss() })
    }
}

/**
 * A text field is open and no phone is connected yet: the code comes by itself, in the corner above the
 * keyboard. Nothing to look for and nothing to press; with a phone connected it stays away.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun PhoneTypeHint() {
    val activity = LocalActivity.current ?: return
    var typing by remember { mutableStateOf(false) }
    LaunchedEffect(activity) {
        while (true) {
            typing = PhoneRemote.isTyping(activity)
            if (typing) PhoneRemote.offer(activity)
            kotlinx.coroutines.delay(600)
        }
    }
    val address = PhoneRemote.address
    if (!typing || PhoneRemote.connected || address == null) return
    val code = remember(address) { runCatching { QrCodeGenerator.generate(address, 420, margin = 1) }.getOrNull() } ?: return
    val title = tr("Type with the phone")
    val text = tr("Scan with the camera and write. Only needed once.")
    // A window of its own that takes no keys: it stands above every dialog, also the one with the text field.
    androidx.compose.runtime.DisposableEffect(code) {
        val dp = activity.resources.displayMetrics.density
        fun line(words: String, size: Float, color: Int) = android.widget.TextView(activity).apply { this.text = words; textSize = size; setTextColor(color) }
        val words = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), 0, 0, 0)
            addView(line(title, 15f, 0xFFF5F5F7.toInt()))
            addView(line(text, 12f, 0xFFB4B4BC.toInt()), (165 * dp).toInt(), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val box = android.widget.LinearLayout(activity).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            val space = (12 * dp).toInt()
            setPadding(space, space, space, space)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xF2121214.toInt()); cornerRadius = 18 * dp }
            addView(android.widget.ImageView(activity).apply { setImageBitmap(code) }, (116 * dp).toInt(), (116 * dp).toInt())
            addView(words)
        }
        val window = android.app.Dialog(activity).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(box)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
                clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                setGravity(android.view.Gravity.TOP or android.view.Gravity.END)
                attributes = attributes.apply { x = (24 * dp).toInt(); y = (24 * dp).toInt() }
                setLayout(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }
        runCatching { window.show() }
        onDispose { runCatching { window.dismiss() } }
    }
}
