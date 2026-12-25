package com.nuvio.tv.livetv.sync

import android.content.Context
import com.nuvio.tv.livetv.data.LiveTvPreferences
import io.mockk.every
import io.mockk.mockk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SportsFollowsSyncTest {
    private val prefs = mockk<LiveTvPreferences>(relaxed = true)
    private val sync by lazy {
        every { prefs.profilesWithOwnDriveSync } returns emptySet()
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        LiveTvDriveSync(context, prefs, mockk(relaxed = true))
    }

    @Test
    fun `local unfollow is not undone by a stale remote snapshot`() {
        val base = follows(pins = listOf("laliga", "nba"))
        val local = follows(pins = listOf("laliga"))
        val remote = follows(pins = listOf("laliga", "nba"))

        val merged = merged(base, local, remote)

        assertEquals(listOf("laliga"), merged.list("pins"))
        assertEquals(emptyList<String>(), merged.list("leagues"))
    }

    @Test
    fun `an unfollow from another device is applied when this device did not change follows`() {
        val base = follows(pins = listOf("a", "b"))
        val local = follows(pins = listOf("a", "b"))
        val remote = follows(pins = listOf("a"))

        assertEquals(listOf("a"), merged(base, local, remote).list("pins"))
    }

    @Test
    fun `a local follow added since the last sync is kept next to a stale remote list`() {
        val base = follows(pins = listOf("a"))
        val local = follows(pins = listOf("a", "b"))
        val remote = follows(pins = listOf("a"))

        assertEquals(listOf("a", "b"), merged(base, local, remote).list("pins"))
    }

    @Test
    fun `each follows entry merges on its own so an unfollow and a reminder edit survive a stale remote`() {
        val base = follows(
            teams = listOf(team("A", "l1"), team("B", "l2")),
            reminders = listOf(reminder("g1", auto = false))
        )
        val local = follows(
            teams = listOf(team("B", "l2")),
            reminders = listOf(reminder("g1", auto = true))
        )
        val remote = follows(
            teams = listOf(team("A", "l1"), team("B", "l2"), team("C", "l3")),
            reminders = listOf(reminder("g1", auto = false))
        )

        val merged = merged(base, local, remote)

        val teamIds = merged.getJSONArray("teams").let { a ->
            (0 until a.length()).map { a.getJSONObject(it).getString("id") }
        }
        assertEquals(listOf("B", "C"), teamIds)
        val reminders = merged.getJSONArray("reminders")
        assertEquals(1, reminders.length())
        assertEquals(true, reminders.getJSONObject(0).getBoolean("a"))
    }

    @Test
    fun `unfollowing a league stored under legacy leagues survives a stale old-format remote`() {
        val base = follows(leagues = listOf("nba"))
        val local = follows()
        val remote = follows(leagues = listOf("nba"))

        val merged = merged(base, local, remote)

        assertEquals(emptyList<String>(), merged.list("pins"))
        assertEquals(emptyList<String>(), merged.list("leagues"))
    }

    @Test
    fun `legacy leagues become pins without duplicating a league in both fields`() {
        val base = follows(leagues = listOf("nba"))
        val local = follows(pins = listOf("nba"))
        val remote = follows(leagues = listOf("nba"))

        val merged = merged(base, local, remote)

        assertEquals(listOf("nba"), merged.list("pins"))
        assertEquals(emptyList<String>(), merged.list("leagues"))
    }

    @Test
    fun `local row reorder is kept even when remote still has the old order`() {
        val base = follows(order = listOf("t:a", "t:b"))
        val local = follows(order = listOf("t:b", "t:a"))
        val remote = follows(order = listOf("t:a", "t:b"))

        assertEquals(listOf("t:b", "t:a"), merged(base, local, remote).list("order"))
    }

    @Test
    fun `per-league listing source choice survives a stale remote and can be cleared`() {
        val changed = merged(
            follows(listingSources = JSONObject().put("l1", "ESPN")),
            follows(listingSources = JSONObject().put("l1", "FOX")),
            follows(listingSources = JSONObject().put("l1", "ESPN"))
        )
        assertEquals("FOX", changed.getJSONObject("listingSources").getString("l1"))

        val cleared = merged(
            follows(listingSources = JSONObject().put("l1", "ESPN")),
            follows(),
            follows(listingSources = JSONObject().put("l1", "ESPN"))
        )
        assertFalse(cleared.has("listingSources"))
    }

    @Test
    fun `drive sync uses the item-wise merge for sports follows and preserves profile keys`() {
        val base = payload(
            "sports_mine" to follows(pins = listOf("laliga", "nba")),
            "sports_mine_p2" to follows(pins = listOf("two"))
        )
        val local = payload(
            "sports_mine" to follows(pins = listOf("laliga")),
            "sports_mine_p2" to follows(pins = listOf("two", "three"))
        )
        val remote = payload(
            "sports_mine" to follows(pins = listOf("laliga", "nba")),
            "sports_mine_p2" to follows(pins = listOf("two"))
        )

        val merged = sync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())

        val main = merged.getJSONObject("sports_mine")
        assertEquals("str", main.getString("t"))
        assertEquals(listOf("laliga"), JSONObject(main.getString("v")).list("pins"))
        val second = merged.getJSONObject("sports_mine_p2")
        assertEquals(listOf("two", "three"), JSONObject(second.getString("v")).list("pins"))
    }

    private fun merged(base: String?, local: String?, remote: String?): JSONObject =
        JSONObject(SportsFollowsSync.merge(base, local, remote)!!)

    private fun entry(raw: String) = JSONObject().put("t", "str").put("v", raw)

    private fun payload(vararg values: Pair<String, String>): JSONObject = JSONObject().apply {
        values.forEach { (key, raw) -> put(key, entry(raw)) }
    }

    private fun follows(
        teams: List<JSONObject> = emptyList(),
        pins: List<String> = emptyList(),
        leagues: List<String> = emptyList(),
        unpinned: List<String> = emptyList(),
        words: List<String> = emptyList(),
        reminders: List<JSONObject> = emptyList(),
        alertGames: List<JSONObject> = emptyList(),
        order: List<String> = emptyList(),
        excludedGuideTitles: List<String> = emptyList(),
        setUp: Boolean = false,
        listingSources: JSONObject? = null
    ): String = JSONObject().apply {
        put("teams", JSONArray(teams))
        put("pins", JSONArray(pins))
        put("leagues", JSONArray(leagues))
        put("unpinned", JSONArray(unpinned))
        put("words", JSONArray(words))
        put("reminders", JSONArray(reminders))
        put("alertGames", JSONArray(alertGames))
        put("order", JSONArray(order))
        put("excludedGuideTitles", JSONArray(excludedGuideTitles))
        put("setUp", setUp)
        if (listingSources != null) put("listingSources", listingSources)
    }.toString()

    private fun JSONObject.list(key: String): List<String> =
        optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()

    private fun team(id: String, league: String, name: String = id): JSONObject =
        JSONObject().put("l", league).put("id", id).put("n", name)

    private fun reminder(id: String, auto: Boolean): JSONObject =
        JSONObject().put("e", id).put("t", "Game").put("s", 1_000L).put("a", auto)
}
