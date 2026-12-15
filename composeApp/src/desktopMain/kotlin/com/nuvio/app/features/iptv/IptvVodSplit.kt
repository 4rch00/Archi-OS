package com.nuvio.app.features.iptv

/**
 * Splits playlist on-demand entries into movies and series.
 *
 * A provider's `m3u_plus` export lists every episode as its own entry ("Show S05 E03"), and those
 * were all treated as movies: they inflated the movie count and pushed real shows out of the Series
 * tab. Episodes are grouped back under their show here, keeping their own playable links, so they
 * appear where they belong and still play without asking the provider again.
 */
internal object IptvVodSplit {
    /** "S05E03", "S5 E3", "S05.E03". */
    private val episodeTag = Regex("""\bS(\d{1,3})\s*[._-]?\s*E(\d{1,4})\b""", RegexOption.IGNORE_CASE)

    /** "5x03", only trusted on a /series/ link so a film named like "2x2" is not caught. */
    private val episodeXTag = Regex("""\b(\d{1,2})x(\d{1,3})\b""", RegexOption.IGNORE_CASE)

    private val seriesLink = Regex("""/series/""", RegexOption.IGNORE_CASE)
    private val movieLink = Regex("""/movies?/""", RegexOption.IGNORE_CASE)

    private class EpisodeOfShow(val show: String, val season: Int, val number: Int?)

    /**
     * The show an entry is an episode of, or null when it is a movie.
     *
     * A `/movies/` link is always a movie. Otherwise an "SxxExx" name decides, and on a `/series/`
     * link an "NxNN" name or a bare show name both count as an episode.
     */
    private fun episodeOf(item: VodItem): EpisodeOfShow? {
        if (movieLink.containsMatchIn(item.url)) return null
        val onSeriesLink = seriesLink.containsMatchIn(item.url)
        val match = episodeTag.find(item.name)
            ?: if (onSeriesLink) episodeXTag.find(item.name) else null
        if (match != null) {
            val show = item.name.substring(0, match.range.first)
                .trim()
                .trimEnd('-', '|', ':', '.', '_', '(', '[')
                .trim()
            return EpisodeOfShow(
                show = show.ifEmpty { item.name },
                season = match.groupValues[1].toIntOrNull() ?: 1,
                number = match.groupValues[2].toIntOrNull(),
            )
        }
        if (onSeriesLink) return EpisodeOfShow(item.name, 1, null)
        return null
    }

    /** Movies stay as they are; episodes become one series entry per show and category. */
    fun split(items: List<VodItem>): List<VodItem> {
        val movies = ArrayList<VodItem>(items.size)
        val shows = LinkedHashMap<String, VodItem>()
        val nextEpisode = HashMap<String, Int>()

        for (item in items) {
            if (item.kind == VodKind.SERIES) continue
            val episode = episodeOf(item)
            if (episode == null) {
                movies += item
                continue
            }
            // The same show can be listed under more than one category on purpose.
            val showKey = "${item.sourceId}|${episode.show.lowercase()}|${item.group}"
            val seasonKey = "$showKey#${episode.season}"
            val number = episode.number ?: ((nextEpisode[seasonKey] ?: 0) + 1)
            nextEpisode[seasonKey] = maxOf(nextEpisode[seasonKey] ?: 0, number)
            val entry = VodEpisode(
                season = episode.season,
                number = number,
                title = item.name,
                url = item.url,
                durationSeconds = item.durationSeconds,
            )
            val existing = shows[showKey]
            shows[showKey] = if (existing == null) {
                VodItem(
                    key = item.sourceId + ":" + IptvLoader.stableId("show|$showKey"),
                    sourceId = item.sourceId,
                    sourceName = item.sourceName,
                    name = episode.show,
                    logo = item.logo,
                    group = item.group,
                    number = shows.size + 1,
                    // Episodes carry the links; a series itself is never played directly.
                    url = "",
                    headers = item.headers,
                    drm = null,
                    kind = VodKind.SERIES,
                    seriesId = "",
                    episodes = listOf(entry),
                    categoryId = item.categoryId.ifBlank { item.group },
                    year = item.year ?: yearInName(episode.show),
                    genre = item.genre,
                )
            } else {
                existing.copy(episodes = existing.episodes + entry)
            }
        }

        return movies + shows.values.map { show ->
            show.copy(episodes = show.episodes.sortedWith(compareBy(VodEpisode::season, VodEpisode::number)))
        }
    }
}
