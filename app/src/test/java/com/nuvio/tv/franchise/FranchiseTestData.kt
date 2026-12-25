package com.nuvio.tv.franchise

import org.json.JSONObject
import java.io.File

internal val assets = listOf(File("src/main/assets/franchises"), File("app/src/main/assets/franchises")).first { it.exists() }

internal val bundledPacks: List<FranchisePack> by lazy {
    val a = JSONObject(File(assets, "packs.json").readText()).getJSONArray("packs")
    (0 until a.length()).map { checkNotNull(FranchisePackParser.parse(a.getJSONObject(it))) { "pack $it" } }
}

internal fun node(
    key: String, tv: Boolean = false, seasons: List<Int> = emptyList(), from: Int? = null, to: Int? = null, group: String = "",
    introduces: List<FranchiseCharacter> = emptyList()
) = FranchiseNode(
    key = key, tmdb = 100, imdb = "tt$key", tv = tv, title = key, year = 2020, group = group, seasons = seasons,
    episodeFrom = from, episodeTo = to, introduces = introduces
)
