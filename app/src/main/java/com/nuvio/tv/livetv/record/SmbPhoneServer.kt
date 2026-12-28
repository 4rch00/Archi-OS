package com.nuvio.tv.livetv.record

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A page on the home network for typing a share's details on a phone, for when the server is not
 * found by "Find on network" (it's on another network, or doesn't announce itself).
 *
 * Same shape as [com.nuvio.tv.livetv.crash.PhoneInputServer]: only while the dialog that asked
 * for it is open, nothing leaves the home network, the port is picked from a small range, and
 * the address carries a random code so nothing else on the network can post to it.
 */
internal object SmbPhoneServer {

    class Handle(val url: String, private val socket: ServerSocket) {
        fun stop() { runCatching { socket.close() } }
    }

    /** The share's details, as typed on the phone. */
    data class Details(
        val host: String,
        val share: String,
        val folder: String,
        val username: String,
        val password: String,
        val port: String,
        val domain: String
    )

    /**
     * Null when there's no home network. [onDetails] is called (on a background thread) with what
     * was sent.
     */
    fun start(title: String, onDetails: (Details) -> Unit): Handle? {
        val ip = localAddress() ?: return null
        val server = bind() ?: return null
        val token = randomToken()
        Thread {
            while (!server.isClosed) {
                val client = try { server.accept() } catch (_: Exception) { break }
                Thread { serve(client, token, title, onDetails) }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; name = "smb-phone"; start() }
        return Handle("http://$ip:${server.localPort}/$token", server)
    }

    private fun bind(): ServerSocket? {
        for (port in 8101..8109) {
            val s = runCatching { ServerSocket(port) }.getOrNull()
            if (s != null) return s
        }
        return runCatching { ServerSocket(0) }.getOrNull()
    }

    private fun randomToken(): String {
        val chars = "abcdefghjkmnpqrstuvwxyz23456789"
        val r = java.security.SecureRandom()
        return (1..6).map { chars[r.nextInt(chars.length)] }.joinToString("")
    }

    private fun localAddress(): String? = runCatching {
        val found = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { nif ->
                nif.inetAddresses.toList()
                    .filter { it is Inet4Address && it.isSiteLocalAddress }
                    .map { nif.name to it.hostAddress }
            }
        (found.firstOrNull { it.first.startsWith("wlan") || it.first.startsWith("eth") }
            ?: found.firstOrNull())?.second
    }.getOrNull()

    private fun serve(client: Socket, token: String, title: String, onDetails: (Details) -> Unit) {
        runCatching {
            client.use { c ->
                c.soTimeout = 15_000
                val reader = c.getInputStream().bufferedReader()
                val request = reader.readLine().orEmpty()
                val headers = HashMap<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val at = line.indexOf(':')
                    if (at > 0) headers[line.substring(0, at).trim().lowercase()] = line.substring(at + 1).trim()
                }
                val target = request.split(' ').getOrNull(1).orEmpty()
                val path = target.substringBefore('?').trim('/')
                val out = c.getOutputStream()

                // The form is posted back to "<token>/send".
                val details = if (request.startsWith("POST") && path == "$token/send") {
                    val length = headers["content-length"]?.toIntOrNull() ?: 0
                    val body = if (length in 1..8192) {
                        val buf = CharArray(length)
                        var read = 0
                        while (read < length) {
                            val n = reader.read(buf, read, length - read)
                            if (n < 0) break
                            read += n
                        }
                        String(buf, 0, read)
                    } else ""
                    parseForm(body)
                } else null

                val html = when {
                    path == token -> page(title, null, null)
                    path == "$token/send" && details != null -> {
                        if (details.host.isNotBlank() && details.share.isNotBlank()) {
                            onDetails(details)
                            page(title, details, "Sent. Look at your TV.")
                        } else page(title, details, "The server and share are needed.")
                    }
                    else -> null
                }
                if (html == null) {
                    val body = "Not found".toByteArray()
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body)
                } else {
                    val body = html.toByteArray(Charsets.UTF_8)
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
                            "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray()
                    )
                    out.write(body)
                }
                out.flush()
            }
        }
    }

    /** Reads an url-encoded form body into the share's fields. */
    internal fun parseForm(body: String): Details {
        val fields = body.split('&').mapNotNull { pair ->
            val at = pair.indexOf('=')
            if (at < 0) null
            // '+' means a space in a form body, so it is decoded as one rather than kept.
            else pair.substring(0, at) to runCatching {
                URLDecoder.decode(pair.substring(at + 1), "UTF-8")
            }.getOrDefault(pair.substring(at + 1))
        }.toMap()
        return Details(
            host = fields["host"].orEmpty().trim(),
            share = fields["share"].orEmpty().trim(),
            folder = fields["folder"].orEmpty().trim(),
            username = fields["username"].orEmpty(),
            password = fields["password"].orEmpty(),
            port = fields["port"].orEmpty().trim(),
            domain = fields["domain"].orEmpty().trim()
        )
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun field(name: String, label: String, value: String?, type: String = "text", placeholder: String = "") =
        """<label>$label<input name="$name" type="$type" value="${esc(value.orEmpty())}" placeholder="${esc(placeholder)}"
        autocapitalize="off" autocorrect="off" spellcheck="false"></label>"""

    private fun page(title: String, values: Details?, msg: String?): String = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(title)}</title>
<style>
body{font-family:-apple-system,Roboto,sans-serif;background:#111;color:#eee;margin:0;padding:18px}
h1{font-size:21px;margin:0 0 10px}
p{color:#aaa;font-size:15px;margin:6px 0 14px}
label{display:block;font-size:13px;color:#aaa;margin:12px 0 0}
input{width:100%;box-sizing:border-box;font-size:17px;padding:13px;border-radius:10px;border:1px solid #333;background:#1b1b1f;color:#eee;margin-top:4px}
button{margin-top:18px;font-size:18px;padding:14px 22px;border:0;border-radius:10px;background:#fff;color:#111;font-weight:600;width:100%}
#msg{color:#7f7;font-size:16px;margin-top:14px}
</style></head><body>
<h1>${esc(title)}</h1>
<p>Type the share's details here and send them to your TV.</p>
<form action="send" method="post" onsubmit="this.action=location.pathname.replace(/\/send$/,'').replace(/\/$/,'')+'/send'">
${field("host", "Server (IP or name)", values?.host, placeholder = "192.168.1.10")}
${field("share", "Share", values?.share, placeholder = "Recordings")}
${field("folder", "Folder (optional)", values?.folder, placeholder = "Nuvio")}
${field("username", "Username", values?.username)}
${field("password", "Password", values?.password, type = "password")}
${field("port", "Port", values?.port?.takeIf { it.isNotBlank() } ?: "445")}
${field("domain", "Domain (optional)", values?.domain)}
<button type="submit">Send to TV</button>
</form>
<div id="msg">${esc(msg ?: "")}</div>
${com.nuvio.tv.games.ArchiTouch.html}</body></html>"""
}
