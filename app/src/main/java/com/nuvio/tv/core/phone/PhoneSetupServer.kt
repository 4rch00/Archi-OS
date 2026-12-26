package com.nuvio.tv.core.phone

import android.content.Context
import com.google.gson.Gson
import com.nuvio.tv.R
import com.nuvio.tv.core.server.DeviceIpAddress
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import java.security.SecureRandom

/**
 * The page behind the QR code. It answers only to the address with the code from the TV screen,
 * and only while that code is shown.
 */
class PhoneSetupServer private constructor(
    private val context: Context,
    private val setup: PhoneSetup,
    private val address: String,
    port: Int,
) : NanoHTTPD(port) {
    private val token = SecureRandom().let { random -> String(CharArray(10) { LETTERS[random.nextInt(LETTERS.length)] }) }
    private val gson = Gson()

    /** Filled by the phone, shown on the TV. */
    private val _added = MutableStateFlow<List<String>>(emptyList())
    val added: StateFlow<List<String>> = _added
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    val url: String get() = "http://$address:$listeningPort/$token"

    override fun serve(session: IHTTPSession): Response {
        val path = session.uri.trim('/')
        if (path.substringBefore('/') != token) return answer(Response.Status.NOT_FOUND, "text/plain", "")
        return runCatching {
            when (session.method to path.substringAfter('/', "")) {
                Method.GET to "" -> page()
                Method.GET to "items" -> json(runBlocking { setup.items() })
                Method.POST to "look" -> json(runBlocking { setup.look(ask(session)) })
                Method.POST to "add" -> {
                    val added = runBlocking { setup.add(ask(session)) }
                    if (added != null) _added.value += added.name
                    json(added ?: Problem(context.getString(R.string.phone_setup_not_added)))
                }
                Method.POST to "remove" -> {
                    runBlocking { setup.remove(gson.fromJson(body(session), Id::class.java).id) }
                    json(Done)
                }
                else -> answer(Response.Status.NOT_FOUND, "text/plain", "")
            }
        }.getOrElse { json(Problem(context.getString(R.string.phone_setup_not_added))) }
    }

    private class Id(val id: String = "")
    private class Problem(val problem: String)
    private object Done { @Suppress("unused") val ok = true }

    private fun ask(session: IHTTPSession): PhoneSetup.Ask = gson.fromJson(body(session), PhoneSetup.Ask::class.java)

    private fun body(session: IHTTPSession): String =
        HashMap<String, String>().also(session::parseBody)["postData"].orEmpty()

    private fun page(): Response {
        _connected.value = true
        val html = context.assets.open("source-setup.html").use { it.readBytes().toString(Charsets.UTF_8) }
        val texts = PAGE_TEXTS.mapValues { (_, id) -> context.getString(id) } + mapOf(
            "tv" to (android.os.Build.MODEL ?: "TV"),
            "lang" to context.resources.configuration.locales[0].toLanguageTag(),
        )
        // Gson writes "<" as \u003c, so nothing in a text can end the script block.
        return answer(Response.Status.OK, "text/html; charset=utf-8", html.replace("/*TEXTS*/{}", gson.toJson(texts)))
    }

    private fun json(value: Any) = answer(Response.Status.OK, "application/json; charset=utf-8", gson.toJson(value))

    private fun answer(status: Response.Status, type: String, text: String): Response =
        newFixedLengthResponse(status, type, text).apply { addHeader("Cache-Control", "no-store") }

    companion object {
        private const val LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"

        /** Null without a home network. */
        fun start(context: Context, setup: PhoneSetup): PhoneSetupServer? {
            val address = DeviceIpAddress.get(context) ?: return null
            return (8100..8110).firstNotNullOfOrNull { port ->
                runCatching { PhoneSetupServer(context.applicationContext, setup, address, port).apply { start(SOCKET_READ_TIMEOUT, true) } }.getOrNull()
            }
        }

        private val PAGE_TEXTS = mapOf(
            "title" to R.string.phone_setup_title,
            "intro" to R.string.phone_setup_intro,
            "paste" to R.string.phone_setup_paste,
            "next" to R.string.phone_setup_next,
            "looking" to R.string.phone_setup_looking,
            "typed" to R.string.phone_setup_typed,
            "server" to R.string.phone_setup_server,
            "user" to R.string.phone_setup_user,
            "password" to R.string.phone_setup_password,
            "mac" to R.string.phone_setup_mac,
            "name" to R.string.phone_setup_name,
            "send" to R.string.phone_setup_send,
            "sending" to R.string.phone_setup_sending,
            "back" to R.string.phone_setup_back,
            "done" to R.string.phone_setup_done,
            "undo" to R.string.phone_setup_undo,
            "undone" to R.string.phone_setup_undone,
            "more" to R.string.phone_setup_more,
            "have" to R.string.phone_setup_have,
            "remove" to R.string.phone_setup_remove,
            "sure" to R.string.phone_setup_sure,
            "help" to R.string.phone_setup_help,
            "helpAddon" to R.string.phone_setup_help_addon,
            "helpLive" to R.string.phone_setup_help_live,
            "helpGuide" to R.string.phone_setup_help_guide,
            "gone" to R.string.phone_setup_gone,
            "addon" to R.string.phone_setup_kind_addon,
            "plugin" to R.string.phone_setup_kind_plugin,
            "m3u" to R.string.phone_setup_kind_m3u,
            "xtream" to R.string.phone_setup_kind_xtream,
            "stalker" to R.string.phone_setup_kind_stalker,
            "guide" to R.string.phone_setup_kind_guide,
        )
    }
}
