package com.nuvio.tv.core.phone

import android.content.Context
import com.google.gson.JsonParser
import com.nuvio.stalker.StalkerConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.data.repository.isTrackingAddon
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.PastedSource
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.model.answering
import com.nuvio.tv.livetv.model.knownBy
import com.nuvio.tv.livetv.model.readPastedSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import okhttp3.Request
import java.net.URLEncoder
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the phone page can do on this TV: say what was pasted, add it, take it away again.
 * Addresses can hold somebody's login, so only names and the site ever go back to the phone.
 */
@Singleton
class PhoneSetup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val addons: AddonRepository,
    private val installer: AddonInstaller,
    private val plugins: PluginManager,
    private val liveTv: LiveTvRepository,
    private val livePreferences: LiveTvPreferences,
) {
    /** The phone's form: the pasted text, and what was still missing. */
    data class Ask(
        val text: String = "",
        val name: String = "",
        val server: String = "",
        val user: String = "",
        val password: String = "",
        val mac: String = "",
    )

    /** [warning]: something to read before adding. [ready] false: [problem] says why. */
    data class Found(
        val kind: String,
        val title: String,
        val detail: String,
        val ready: Boolean = true,
        val problem: String? = null,
        val warning: String? = null,
        /** The name is only a guess and may be changed. */
        val canRename: Boolean = false,
    )

    data class Item(val id: String, val kind: String, val name: String, val site: String)

    data class Added(val name: String, val note: String, val id: String)

    private sealed interface Checked {
        data class AddonFile(val url: String, val addon: Addon) : Checked
        data class Repository(val url: String) : Checked
        data class Live(val source: PastedSource) : Checked
    }

    /** What was looked at last, by its text, so "add" doesn't have to ask the site again. */
    private val checked = ConcurrentHashMap<String, Checked>()
    private val http by lazy {
        ForkHttp.builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    }

    suspend fun look(ask: Ask): Found {
        checked.clear()
        val source = read(ask)?.let { if (it is PastedSource.Login) it.answering { place -> open(place, MANIFEST_BYTES) } else it } ?: return Found("none", "", "", ready = false, problem = text(R.string.phone_setup_not_recognised))
        return when (source) {
            is PastedSource.Link -> {
                if (source.onlyServer) return Found("none", site(source.url), "", ready = false, problem = com.nuvio.tv.core.i18n.tr("That is only the server. Its username and password are still missing. Put them into the two fields."))
                val start = open(source.url, OPENING_BYTES)
                    ?: return unreachable(source.url)
                val known = source.knownBy(start)
                    ?: return Found("none", site(source.url), "", ready = false, problem = text(R.string.phone_setup_unknown_link))
                if (known is PastedSource.Manifest) lookAtManifest(known.url, ask) else lookAtLive(known, ask, reached = true)
            }
            is PastedSource.Manifest -> lookAtManifest(source.url, ask)
            else -> lookAtLive(source, ask, reached = false)
        }
    }

    private fun read(ask: Ask): PastedSource? {
        val parts = listOf(
            ask.text,
            ask.server.takeIf { it.isNotBlank() }?.let { "server: ${it.trim()}" },
            ask.user.takeIf { it.isNotBlank() }?.let { "user: ${it.trim()}" },
            ask.password.takeIf { it.isNotBlank() }?.let { "password: ${it.trim()}" },
            ask.mac.takeIf { it.isNotBlank() }?.let { "mac: ${it.trim()}" },
        )
        return readPastedSource(parts.filterNotNull().joinToString("\n"))
    }

    private suspend fun lookAtManifest(url: String, ask: Ask): Found {
        val file = open(url, MANIFEST_BYTES) ?: return unreachable(url)
        val json = runCatching { JsonParser.parseString(file).asJsonObject }.getOrNull()
            ?: return Found("none", site(url), "", ready = false, problem = text(R.string.phone_setup_unknown_link))
        val name = runCatching { json["name"].asString }.getOrNull()?.takeIf { it.isNotBlank() } ?: site(url)
        if (json.has("scrapers")) {
            checked[key(ask)] = Checked.Repository(url)
            return Found("plugin", name, site(url), warning = text(R.string.phone_setup_plugin_note))
        }
        if (!json.has("resources") && !json.has("catalogs")) {
            return Found("none", name, site(url), ready = false, problem = text(R.string.phone_setup_unknown_link))
        }
        val base = url.replace("/manifest.json", "").trimEnd('/')
        return when (val result = addons.fetchAddon(base)) {
            is NetworkResult.Success -> {
                checked[key(ask)] = Checked.AddonFile(base, result.data)
                val known = addons.getInstalledAddons().first().any { it.baseUrl.trimEnd('/').equals(base, ignoreCase = true) }
                Found(
                    kind = "addon",
                    title = result.data.displayName.ifBlank { name },
                    detail = site(url),
                    ready = !known,
                    problem = if (known) text(R.string.phone_setup_already_there) else null,
                    warning = if (result.data.isTrackingAddon) text(R.string.addon_tracking_consent_body) else null,
                )
            }
            else -> unreachable(url)
        }
    }

    private fun lookAtLive(source: PastedSource, ask: Ask, reached: Boolean): Found {
        checked[key(ask)] = Checked.Live(source)
        return when (source) {
            is PastedSource.Login -> lookAtLogin(source)
            is PastedSource.Portal -> Found("stalker", siteName(source.url), source.mac, canRename = true)
            is PastedSource.Guide -> Found("guide", siteName(source.url), site(source.url), canRename = true)
            is PastedSource.Playlist -> {
                val start = if (reached) "#EXTM3U" else open(source.url, OPENING_BYTES)
                Found(
                    "m3u", siteName(source.url), site(source.url), canRename = true,
                    // The TV can still add it: some providers only answer to a player.
                    warning = if (start == null) text(R.string.phone_setup_not_reached, site(source.url)) else null,
                )
            }
            is PastedSource.Link, is PastedSource.Manifest -> error("read before")
        }
    }

    /** Asks the provider whether the login is right, and until when. */
    private fun lookAtLogin(login: PastedSource.Login): Found {
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        val found = Found("xtream", siteName(login.server), site(login.server), canRename = true)
        val answer = open("${login.server}/player_api.php?username=${enc(login.user)}&password=${enc(login.password)}", MANIFEST_BYTES)
            ?: return found.copy(warning = text(R.string.phone_setup_not_reached, site(login.server)))
        val info = runCatching { JsonParser.parseString(answer).asJsonObject["user_info"].asJsonObject }.getOrNull()
            ?: return found.copy(warning = text(R.string.phone_setup_not_reached, site(login.server)))
        fun value(name: String) = runCatching { info[name].asString }.getOrNull()
        if (value("auth") == "0") return found.copy(ready = false, problem = text(R.string.phone_setup_wrong_login))
        val end = value("exp_date")?.toLongOrNull()?.takeIf { it > 0 }?.let { it * 1000 }
        val until = end?.let { DateFormat.getDateInstance(DateFormat.LONG).format(Date(it)) }
        return found.copy(
            detail = if (until == null) text(R.string.phone_setup_login_ok) else text(R.string.phone_setup_login_until, until),
            warning = if (end != null && end < System.currentTimeMillis()) text(R.string.phone_setup_login_over) else null,
        )
    }

    /** Null: nothing that was looked at before, or the source refused. */
    suspend fun add(ask: Ask): Added? = when (val source = checked[key(ask)]) {
        null -> null
        is Checked.AddonFile -> {
            val rows = installer.install(source.url, source.addon)
            Added(
                source.addon.displayName.ifBlank { source.addon.name },
                if (rows.shown < rows.all) text(R.string.phone_setup_added_rows, rows.shown, rows.all) else text(R.string.phone_setup_added_addon),
                shortId("addon", source.url),
            )
        }
        is Checked.Repository -> plugins.addRepository(source.url).getOrNull()?.let {
            Added(it.name, text(R.string.phone_setup_added_plugin, it.scraperCount), "plugin:${it.id}")
        }
        is Checked.Live -> addLive(source.source, ask.name.trim())
    }?.also { checked.clear() }

    private suspend fun addLive(source: PastedSource, wantedName: String): Added {
        fun name(address: String) = wantedName.take(MAX_NAME).ifBlank { siteName(address) }
        val loading = text(R.string.phone_setup_added_live)
        return when (source) {
            is PastedSource.Playlist -> Added(
                name(source.url), loading,
                "list:" + liveTv.addPlaylist(name(source.url), source.url, epgUrl = source.guide),
            )
            is PastedSource.Login -> Added(
                name(source.server), loading,
                "list:" + liveTv.addXtream(name(source.server), source.server, source.user, source.password, epgUrl = source.guide),
            )
            is PastedSource.Portal -> Added(
                name(source.url), loading,
                "list:" + liveTv.addStalker(
                    name(source.url),
                    StalkerConfig(source.url, source.mac),
                    epgUrl = source.guide,
                ),
            )
            is PastedSource.Guide -> Added(
                name(source.url), text(R.string.phone_setup_added_guide),
                "guide:" + liveTv.addEpg(name(source.url), source.url),
            )
            is PastedSource.Link, is PastedSource.Manifest -> error("read before")
        }
    }

    suspend fun remove(id: String) {
        val target = id.substringAfter(':')
        when (id.substringBefore(':')) {
            "addon" -> addons.getInstalledAddons().first()
                .firstOrNull { shortId("addon", it.baseUrl) == id }?.let { addons.removeAddon(it.baseUrl) }
            "plugin" -> plugins.removeRepository(target)
            "list" -> liveTv.removePlaylist(target)
            "guide" -> liveTv.removeEpg(target)
        }
    }

    suspend fun items(): List<Item> =
        addons.getInstalledAddons().first().map {
            Item(shortId("addon", it.baseUrl), "addon", it.displayName.ifBlank { site(it.baseUrl) }, site(it.baseUrl))
        } + plugins.repositories.first().map {
            Item("plugin:${it.id}", "plugin", it.name.ifBlank { site(it.url) }, site(it.url))
        } + livePreferences.currentPlaylists().filterNot { it.isSeries }.map {
            Item("list:${it.id}", if (it.isXtream) "xtream" else if (it.isStalker) "stalker" else "m3u", it.name, site(it.url.ifBlank { it.xtreamServer }))
        } + livePreferences.currentEpgSources().map {
            Item("guide:${it.id}", "guide", it.name, site(it.url))
        }

    /** The address itself stays on the TV. */
    private fun shortId(kind: String, address: String) = "$kind:${address.trimEnd('/').hashCode().toUInt().toString(16)}"

    private fun key(ask: Ask) = ask.copy(name = "").toString()

    private fun unreachable(url: String) =
        Found("none", site(url), "", ready = false, problem = text(R.string.phone_setup_unreachable, site(url)))

    private fun open(url: String, limit: Long): String? = runCatching {
        http.newCall(Request.Builder().url(PlaylistSource.tidyLink(url)).build()).execute().use { response ->
            if (!response.isSuccessful) return null
            response.body?.source()?.let { body ->
                body.request(limit)
                body.buffer.readUtf8(minOf(limit, body.buffer.size))
            }
        }
    }.getOrNull()

    private fun text(id: Int, vararg values: Any) = context.getString(id, *values)

    private companion object {
        const val OPENING_BYTES = 2_048L
        const val MANIFEST_BYTES = 2_000_000L
        const val MAX_NAME = 80
    }
}

/** "https://token@v3.example.com:8080/secret/manifest.json" is only "v3.example.com". */
internal fun site(address: String): String =
    address.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':')

/** A first name for a list: "tv.example.com" becomes "Example". */
internal fun siteName(address: String): String {
    val host = site(address)
    if (host.all { it.isDigit() || it == '.' }) return host
    val parts = host.split('.').filter { it.isNotEmpty() }
    return parts.getOrElse(parts.size - 2) { host }.replaceFirstChar(Char::uppercase)
}
