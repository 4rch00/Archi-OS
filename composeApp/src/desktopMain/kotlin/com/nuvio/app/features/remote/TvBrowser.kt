package com.nuvio.app.features.remote

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.games.GameHttp
import com.nuvio.app.features.games.GameLogo
import com.nuvio.app.features.games.start
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Robot
import java.awt.Window
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * For televisions that know no wireless display: their own browser opens a short address and shows the
 * app's window. Only the picture, only in the home network, and only while the address is on the screen's list.
 */
internal object TvBrowser {
    private var server: Server? = null

    var address by mutableStateOf<String?>(null)
        private set

    /** A television is looking right now. */
    val watched: Boolean get() = server?.watched == true

    fun start(window: Window) {
        if (server != null) return
        val made = runCatching { Server(window).start() }.getOrNull() ?: return
        server = made
        thread(isDaemon = true, name = "tv-browser") { val at = made.address; SwingUtilities.invokeLater { if (server === made) address = at } }
    }

    fun stop() {
        server?.stop()
        server = null
        address = null
    }

    private class Server(private val window: Window) : GameHttp(newCode(), listOf(8790, 8791, 8792)) {
        @Volatile private var number = 0
        @Volatile private var picture = ByteArray(0)
        @Volatile private var asked = 0L
        private var filming = false

        val watched: Boolean get() = System.nanoTime() - asked < 4_000_000_000L
        override val stamp: String get() = "$number"
        override val logo get() = GameLogo.QUIZ

        // Old televisions have old browsers: nothing newer than they know.
        override val page: String = """<!doctype html><html><head><meta charset="utf-8"><title>4RCHI0S</title><style>
html,body{margin:0;height:100%;background:#000;overflow:hidden}img{position:absolute;left:0;top:0;width:100%;height:100%;object-fit:contain}
p{position:absolute;left:0;right:0;top:45%;text-align:center;color:#999;font:600 28px sans-serif}</style></head><body><p id="p">4RCHI0S</p><img id="a"><script>
var base=location.pathname.replace(/\/+${'$'}/,''),img=document.getElementById('a'),p=document.getElementById('p'),v='',bad=0;
function next(){var x=new XMLHttpRequest();x.open('GET',base+'/picture?v='+v,true);x.responseType='blob';x.timeout=5000;
x.onload=function(){if(x.status!==200)return fail();v=x.getResponseHeader('X-Number')||(''+(+v+1));bad=0;var u=URL.createObjectURL(x.response);img.onload=function(){URL.revokeObjectURL(u);p.style.display='none';next()};img.onerror=fail;img.src=u};
x.onerror=x.ontimeout=fail;x.send()}
function fail(){v='';bad++;if(bad>2){p.style.display='block';p.innerHTML='${tr("Not connected").replace("'", "")} …'}setTimeout(next,700)}
document.onclick=document.onkeydown=function(){var e=document.documentElement,f=e.requestFullscreen||e.webkitRequestFullscreen;if(f)try{f.call(e)}catch(z){}};next();
</script></body></html>"""

        override fun handle(post: Boolean, what: String, fields: Map<String, String>): Reply? {
            if (what != "picture") return null
            asked = System.nanoTime()
            film()
            await(fields["v"])
            return Reply("image/jpeg", picture).takeIf { picture.isNotEmpty() }
        }

        @Synchronized
        private fun film() {
            if (filming) return
            filming = true
            thread(isDaemon = true, name = "tv-picture") {
                runCatching {
                    val robot = Robot()
                    val writer = ImageIO.getImageWritersByFormatName("jpg").next()
                    val quality = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.72f }
                    while (watched) {
                        val from = System.nanoTime()
                        // Never anything but the app itself: with another window in front the last picture stays.
                        if (window.isShowing && Window.getWindows().any { it.isActive }) runCatching {
                            val at = window.locationOnScreen
                            val shot = robot.createScreenCapture(Rectangle(at.x, at.y, window.width, window.height))
                            val scale = minOf(1.0, 1280.0 / shot.width)
                            val small = BufferedImage((shot.width * scale).toInt().coerceAtLeast(2), (shot.height * scale).toInt().coerceAtLeast(2), BufferedImage.TYPE_INT_RGB)
                            small.createGraphics().apply {
                                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                                drawImage(shot, 0, 0, small.width, small.height, null)
                                dispose()
                            }
                            val out = ByteArrayOutputStream(160_000)
                            ImageIO.createImageOutputStream(out).use { writer.output = it; writer.write(null, IIOImage(small, null, null), quality) }
                            picture = out.toByteArray()
                            number++
                        }
                        val took = (System.nanoTime() - from) / 1_000_000
                        Thread.sleep((50 - took).coerceIn(5, 50))
                    }
                    writer.dispose()
                }
                synchronized(this@Server) { filming = false }
            }
        }
    }
}
