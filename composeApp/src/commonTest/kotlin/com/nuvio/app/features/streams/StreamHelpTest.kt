package com.nuvio.app.features.streams

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.search.sameTitleElsewhere
import kotlin.test.Test
import kotlin.test.assertEquals

class StreamHelpTest {
    @Test
    fun everySourceSaysWhyThereIsNothing() {
        val groups = listOf(
            AddonStreamGroup(addonName = "A", addonId = "a", streams = emptyList()),
            AddonStreamGroup(addonName = "B", addonId = "b", streams = emptyList(), error = "timeout"),
        )

        assertEquals(
            listOf("B" to SourceVerdict.Failed, "A" to SourceVerdict.Answered, "C" to SourceVerdict.NotMeant),
            sourceVerdicts(groups, installed = listOf("A", "B", "C")),
        )
    }

    @Test
    fun theSameTitleIsFoundUnderAnotherEntry() {
        fun entry(id: String, type: String, name: String) = MetaPreview(id = id, type = type, name = name)
        val found = listOf(
            entry("tt1", "movie", "Dune"),
            entry("tmdb:2", "movie", "Dune: Part One"),
            entry("kitsu:3", "series", "Dune"),
            entry("tt4", "movie", "Pretty Woman"),
        ).sameTitleElsewhere(title = "Dune", type = "movie", id = "tt1")

        assertEquals(listOf("tmdb:2"), found.map { it.id })
    }
}
