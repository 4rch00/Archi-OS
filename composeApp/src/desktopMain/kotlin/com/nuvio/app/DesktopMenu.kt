package com.nuvio.app

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.nuvio.app.core.storage.DesktopStorage

/** One place in the menu. */
internal data class MenuEntry(val section: DesktopSection, val shown: Boolean)

/** The order of the sections in the menu and which are hidden, on this computer. */
internal object DesktopMenu {
    private const val KEY = "sections"
    private val store by lazy { DesktopStorage.store("archi_menu") }

    var entries by mutableStateOf(runCatching { read(store.getString(KEY)) }.getOrElse { read(null) })
        private set

    val shown: List<DesktopSection> get() = entries.filter { it.shown }.map { it.section }

    fun change(next: List<MenuEntry>) {
        entries = next
        runCatching { store.putString(KEY, write(next)) }
    }

    internal fun write(entries: List<MenuEntry>) = entries.joinToString(",") { (if (it.shown) "" else "-") + it.section.name }

    /** Sections added by an update are not in what was saved: they come last, visible. */
    internal fun read(text: String?): List<MenuEntry> {
        val saved = text.orEmpty().split(',').mapNotNull { part ->
            val section = DesktopShippedSections.firstOrNull { it.name == part.removePrefix("-") } ?: return@mapNotNull null
            MenuEntry(section, !part.startsWith("-"))
        }.distinctBy { it.section }
        return saved + DesktopShippedSections.filter { section -> saved.none { it.section == section } }.map { MenuEntry(it, true) }
    }

    internal fun moved(entries: List<MenuEntry>, from: Int, by: Int): List<MenuEntry> {
        val to = from + by
        if (from !in entries.indices || to !in entries.indices) return entries
        return entries.toMutableList().apply { add(to, removeAt(from)) }
    }
}

@Composable
internal fun DesktopMenuDialog(entries: List<MenuEntry>, onChange: (List<MenuEntry>) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(color = Color(0xFF1A1A1D), contentColor = Color(0xFFF5F5F7), shape = RoundedCornerShape(16.dp), modifier = Modifier.width(420.dp)) {
            Column(Modifier.padding(20.dp)) {
                Text(tr("Edit menu"), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont)
                Text(tr("Sort the sections and hide what you don't use. Hidden ones come back here: Settings, Layout, Menu items."), fontSize = 12.sp, color = Color(0xFF9A9AA2))
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    entries.forEachIndexed { index, entry ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF232327)).padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                label(entry.section),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (entry.shown) Color(0xFFF5F5F7) else Color(0xFF7A7A82),
                                modifier = Modifier.weight(1f),
                            )
                            Move(Icons.Filled.KeyboardArrowUp, "Move up", index > 0) { onChange(DesktopMenu.moved(entries, index, -1)) }
                            Move(Icons.Filled.KeyboardArrowDown, "Move down", index < entries.lastIndex) { onChange(DesktopMenu.moved(entries, index, 1)) }
                            Switch(
                                checked = entry.shown,
                                onCheckedChange = { on -> onChange(entries.map { if (it.section == entry.section) it.copy(shown = on) else it }) },
                                modifier = Modifier.scale(0.78f),
                                colors = SwitchDefaults.colors(
                                    checkedTrackColor = Color(0xFFE6E6E9), checkedThumbColor = Color(0xFF17171A),
                                    uncheckedTrackColor = Color(0xFF2A2A2F), uncheckedThumbColor = Color(0xFF8A8A92), uncheckedBorderColor = Color(0xFF4A4A52),
                                ),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        tr("Done"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF101012),
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFF5F5F7)).clickable(onClick = onDismiss)
                            .padding(horizontal = 20.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

private fun label(section: DesktopSection) = when (section) {
    DesktopSection.LIVE_TV -> "Live TV"
    DesktopSection.SPORTS -> "Sports"
    DesktopSection.YOUTUBE -> "OneTube"
    DesktopSection.MUSIC -> "Music"
    DesktopSection.GAMES -> "Games"
    DesktopSection.CALENDAR -> "Calendar"
}

@Composable
private fun Move(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(34.dp)) {
        Icon(icon, contentDescription = description, tint = if (enabled) Color(0xFFB9B9BE) else Color(0xFF3A3A40), modifier = Modifier.size(20.dp))
    }
}
