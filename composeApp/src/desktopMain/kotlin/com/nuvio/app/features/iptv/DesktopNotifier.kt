package com.nuvio.app.features.iptv

import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities

/**
 * Shows a native Windows notification for a reminder or recording.
 *
 * The app has a tray icon it can borrow: AWT's [TrayIcon.displayMessage] is the only notification
 * surface available without an extra dependency, and Windows renders it as a real balloon/toast
 * even when the window is in the background. When the system has no tray (a locked-down desktop),
 * this quietly does nothing and the in-app banner remains the fallback.
 */
internal object DesktopNotifier {
    private var trayIcon: TrayIcon? = null
    private var failed = false

    /** True when this machine can show a tray balloon at all. */
    val isAvailable: Boolean
        get() = !failed && runCatching { SystemTray.isSupported() }.getOrDefault(false)

    fun notify(title: String, message: String) {
        if (failed) return
        if (!runCatching { SystemTray.isSupported() }.getOrDefault(false)) {
            failed = true
            return
        }
        runCatching {
            val icon = trayIcon ?: createTrayIcon().also { trayIcon = it }
            SwingUtilities.invokeLater {
                runCatching { icon.displayMessage(title, message, TrayIcon.MessageType.NONE) }
            }
        }.onFailure { failed = true }
    }

    private fun createTrayIcon(): TrayIcon {
        val tray = SystemTray.getSystemTray()
        val image = trayIconImage(tray.trayIconSize.width.coerceAtLeast(16))
        val icon = TrayIcon(image, "ArchisOS").apply {
            isImageAutoSize = true
            setToolTip("ArchisOS")
        }
        tray.add(icon)
        return icon
    }

    /**
     * A small red dot: the app has no bundled tray image, and a generated one keeps this free of
     * resource plumbing. It is only ever shown at tray size.
     */
    private fun trayIconImage(size: Int): BufferedImage =
        BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).also { image ->
            val g: Graphics2D = image.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.color = Color(0xFF, 0x2D, 0x55)
                g.fillOval(0, 0, size - 1, size - 1)
                g.color = Color.WHITE
                val inset = size / 3
                g.fillRoundRect(inset, inset, size - inset * 2, size - inset * 2, inset, inset)
            } finally {
                g.dispose()
            }
        }
}
