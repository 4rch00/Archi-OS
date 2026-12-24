package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The store's pure rules: listing order, search, categories, the Add button's states, updates and status lines. */
class MusicModuleStoreLogicTest {

    private fun entry(
        name: String,
        url: String = "https://github.com/maker/${name.lowercase().replace(' ', '-')}",
        category: String = MusicModuleCategories.LOOKS,
        compat: MusicModuleCompatibility = MusicModuleCompatibility.WORKS_NOW,
        id: String? = null,
        version: String? = null,
        author: String? = null,
        description: String = "",
        flairs: List<String> = emptyList(),
        icon: String? = null,
        kinds: List<String> = listOf(MusicModuleKinds.LOOK),
        sourceId: String = "mochy",
    ) = MusicModuleCatalogEntry(
        sourceId = sourceId,
        name = name,
        description = description,
        url = url,
        adds = emptyList(),
        kinds = kinds,
        author = author,
        icon = icon,
        id = id,
        version = version,
        category = category,
        flairs = flairs,
        compatibility = compat,
    )

    private fun pack(
        id: String,
        name: String = id,
        link: String = "https://github.com/maker/$id",
        compat: MusicModuleCompatibility = MusicModuleCompatibility.WORKS_NOW,
        sha: String? = null,
    ) = MusicModuleEssential(
        sourceId = "mochy-essentials",
        id = id,
        name = name,
        author = "Mochy",
        description = "A starter pack",
        version = "1.0",
        icon = null,
        link = link,
        sha256 = sha,
        kinds = listOf(MusicModuleKinds.LOOK),
        compatibility = compat,
    )

    private fun installed(
        id: String,
        name: String = id,
        source: MusicModuleSource = MusicModuleSource(MusicModuleSourceType.CATALOG, url = "https://example.com/$id.zip"),
        updateVersion: String? = null,
        version: String = "1.0",
    ) = InstalledModule(
        id = id,
        name = name,
        version = version,
        source = source,
        installedAt = 1L,
        updatedAt = 1L,
        updateVersion = updateVersion,
    )

    private fun snapshot(
        enabled: Boolean = true,
        fromCache: Boolean = false,
        fetchedAt: Long? = 100L,
        problem: MusicModuleProblem? = null,
        entries: List<MusicModuleCatalogEntry> = listOf(entry("A")),
    ) = MusicModuleCatalogSnapshot(
        source = MusicModuleCatalogSource("s", "S", "https://example.com/c.json", enabled = enabled),
        entries = entries,
        fetchedAt = fetchedAt,
        fromCache = fromCache,
        problem = problem,
    )

    // ---- listing and order ----

    @Test
    fun workingModulesComeFirstThenByNameIgnoringCase() {
        val items = MusicStoreLogic.items(
            listOf(
                entry("zebra"),
                entry("Beta", compat = MusicModuleCompatibility.NEEDS_NEWER_APP),
                entry("alpha"),
                entry("Apple", compat = MusicModuleCompatibility.NEEDS_NEWER_APP),
            ),
            emptyList(),
        )
        assertEquals(listOf("alpha", "zebra", "Apple", "Beta"), items.map { it.name })
    }

    @Test
    fun entriesAndPacksAreMergedOnceEach() {
        val e = entry("Glass")
        val items = MusicStoreLogic.items(listOf(e, e), listOf(pack("starter"), pack("starter")))
        assertEquals(2, items.size)
        assertEquals(1, items.count { it.isEssential })
        assertEquals(MusicModuleCategories.PACKS, items.first { it.isEssential }.category)
    }

    @Test
    fun aPackAndAModuleWithTheSameNameStayApart() {
        val items = MusicStoreLogic.items(listOf(entry("Starter")), listOf(pack("starter", name = "Starter")))
        assertEquals(2, items.size)
        assertEquals(2, items.map { it.key }.toSet().size)
    }

    // ---- search ----

    @Test
    fun searchNeedsEveryWordAndIgnoresCase() {
        val items = MusicStoreLogic.items(
            listOf(
                entry("Glass Look", author = "Maker", description = "Frosted player"),
                entry("Glass Lyrics", category = MusicModuleCategories.LYRICS, description = "Big words"),
                entry("Neon", description = "Frosted glow"),
            ),
            emptyList(),
        )
        assertEquals(listOf("Glass Look", "Glass Lyrics"), MusicStoreLogic.search(items, "GLASS").map { it.name })
        assertEquals(listOf("Glass Look"), MusicStoreLogic.search(items, "glass frosted").map { it.name })
        assertTrue(MusicStoreLogic.search(items, "glass missing").isEmpty())
    }

    @Test
    fun searchLooksAtAuthorFlairsAndCategoryToo() {
        val items = MusicStoreLogic.items(
            listOf(
                entry("One", author = "Ada Maker"),
                entry("Two", flairs = listOf("hi-res")),
                entry("Three", category = MusicModuleCategories.MINIGAMES),
            ),
            emptyList(),
        )
        assertEquals(listOf("One"), MusicStoreLogic.search(items, "ada").map { it.name })
        assertEquals(listOf("Two"), MusicStoreLogic.search(items, "hi-res").map { it.name })
        assertEquals(listOf("Three"), MusicStoreLogic.search(items, "minigames").map { it.name })
    }

    @Test
    fun searchPutsNameStartsBeforeNameContainsBeforeOthers() {
        val items = MusicStoreLogic.items(
            listOf(
                entry("Tools for glass", description = "x"),
                entry("Glassy", description = "x"),
                entry("Plain", description = "uses glass inside"),
                entry("Maker's", author = "glass maker"),
            ),
            emptyList(),
        )
        assertEquals(
            listOf("Glassy", "Tools for glass", "Maker's", "Plain"),
            MusicStoreLogic.search(items, "glass").map { it.name },
        )
    }

    @Test
    fun aBlankSearchReturnsEverythingInStoreOrder() {
        val items = MusicStoreLogic.items(listOf(entry("b"), entry("a")), emptyList())
        assertEquals(listOf("a", "b"), MusicStoreLogic.search(items, "   ").map { it.name })
        assertTrue(MusicStoreLogic.tokens("  ").isEmpty())
        assertEquals(listOf("two", "words"), MusicStoreLogic.tokens(" Two,  WORDS "))
    }

    // ---- categories ----

    @Test
    fun categoriesFollowTheShelfOrderAndSkipEmptyOnes() {
        val items = MusicStoreLogic.items(
            listOf(
                entry("t1", category = MusicModuleCategories.TOOLS),
                entry("l1", category = MusicModuleCategories.LOOKS),
                entry("l2", category = MusicModuleCategories.LOOKS),
                entry("s1", category = MusicModuleCategories.SOURCES),
            ),
            emptyList(),
        )
        assertEquals(
            listOf(MusicModuleCategories.LOOKS to 2, MusicModuleCategories.SOURCES to 1, MusicModuleCategories.TOOLS to 1),
            MusicStoreLogic.categoryCounts(items),
        )
    }

    @Test
    fun anUnknownCategoryIsKeptAfterTheKnownOnes() {
        val items = MusicStoreLogic.items(
            listOf(entry("l1", category = MusicModuleCategories.LOOKS), entry("odd", category = "holograms")),
            emptyList(),
        )
        assertEquals(listOf(MusicModuleCategories.LOOKS, "holograms"), MusicStoreLogic.categoryCounts(items).map { it.first })
        assertEquals(listOf(MusicModuleCategories.LOOKS, "holograms"), MusicStoreLogic.groupByCategory(items).map { it.category })
    }

    @Test
    fun groupsHoldTheirOwnItemsInStoreOrder() {
        val items = MusicStoreLogic.items(
            listOf(
                entry("b", category = MusicModuleCategories.LOOKS),
                entry("a", category = MusicModuleCategories.LOOKS),
                entry("c", category = MusicModuleCategories.LYRICS),
            ),
            emptyList(),
        )
        val groups = MusicStoreLogic.groupByCategory(items)
        assertEquals(listOf(MusicModuleCategories.LOOKS, MusicModuleCategories.LYRICS), groups.map { it.category })
        assertEquals(listOf("a", "b"), groups[0].items.map { it.name })
        assertEquals(listOf("c"), groups[1].items.map { it.name })
    }

    @Test
    fun oneCategoryOrAllCanBeChosen() {
        val items = MusicStoreLogic.items(
            listOf(entry("b", category = MusicModuleCategories.LOOKS), entry("a", category = MusicModuleCategories.INFO)),
            emptyList(),
        )
        assertEquals(listOf("b"), MusicStoreLogic.inCategory(items, MusicModuleCategories.LOOKS).map { it.name })
        assertEquals(listOf("a", "b"), MusicStoreLogic.inCategory(items, null).map { it.name })
        assertTrue(MusicStoreLogic.inCategory(items, MusicModuleCategories.TOOLS).isEmpty())
    }

    @Test
    fun noItemsMeansNoCategories() {
        assertTrue(MusicStoreLogic.categoryCounts(emptyList()).isEmpty())
        assertTrue(MusicStoreLogic.groupByCategory(emptyList()).isEmpty())
    }

    // ---- featured ----

    @Test
    fun essentialsPacksAreWhatIsFeaturedWhenTheListHasAny() {
        val items = MusicStoreLogic.items(listOf(entry("Glass")), listOf(pack("b-pack"), pack("a-pack")))
        assertEquals(listOf("a-pack", "b-pack"), MusicStoreLogic.featured(items).map { it.name })
    }

    @Test
    fun withoutEssentialsTheFirstWorkingModulesWithAPictureAreFeatured() {
        val entries = (1..9).map { entry("m$it", icon = if (it % 2 == 0) "https://example.com/$it.png" else null) } +
            entry("Locked", compat = MusicModuleCompatibility.NEEDS_NEWER_APP, icon = "https://example.com/x.png")
        val featured = MusicStoreLogic.featured(MusicStoreLogic.items(entries, emptyList()))
        assertEquals(6, featured.size)
        assertTrue(featured.all { it.worksNow })
        assertTrue(featured.take(4).all { it.icon != null })
    }

    // ---- what is already in, and the Add button ----

    @Test
    fun aPlainModuleReadsAddAndANewlyFailedOneReadsRetry() {
        val item = MusicStoreLogic.item(entry("Glass"))
        assertEquals(MusicStoreAddState.ADD, MusicStoreLogic.addState(item, emptyList(), emptySet(), emptySet()))
        assertEquals(MusicStoreAddState.RETRY, MusicStoreLogic.addState(item, emptyList(), emptySet(), setOf(item.key)))
    }

    @Test
    fun workInProgressReadsAdding() {
        val item = MusicStoreLogic.item(entry("Glass"))
        assertEquals(MusicStoreAddState.ADDING, MusicStoreLogic.addState(item, emptyList(), setOf(item.key), emptySet()))
        // adding wins over an old failure
        assertEquals(MusicStoreAddState.ADDING, MusicStoreLogic.addState(item, emptyList(), setOf(item.key), setOf(item.key)))
    }

    @Test
    fun anInstalledCopyReadsAddedWhetherMatchedByIdLinkOrGitHubProject() {
        val byId = MusicStoreLogic.item(entry("Glass", url = "https://example.com/g.zip", id = "glass.look"))
        val byLink = MusicStoreLogic.item(entry("Linked", url = "https://example.com/linked.zip/"))
        val byProject = MusicStoreLogic.item(entry("Proj", url = "https://github.com/Maker/Proj"))
        val list = listOf(
            installed("glass.look", source = MusicModuleSource(MusicModuleSourceType.FILE, fileName = "g.zip")),
            installed("other", source = MusicModuleSource(MusicModuleSourceType.LINK, url = "https://example.com/linked.zip")),
            installed(
                "proj-mod",
                source = MusicModuleSource(MusicModuleSourceType.GITHUB, url = "https://github.com/maker/proj", owner = "maker", repo = "proj"),
            ),
        )
        listOf(byId, byLink, byProject).forEach {
            assertEquals(it.name, MusicStoreAddState.ADDED, MusicStoreLogic.addState(it, list, emptySet(), emptySet()))
        }
        assertEquals("glass.look", MusicStoreLogic.installedFor(byId, list)?.id)
    }

    @Test
    fun anAddedModuleBeatsAnOldFailure() {
        val item = MusicStoreLogic.item(entry("Glass", id = "glass"))
        val state = MusicStoreLogic.addState(item, listOf(installed("glass")), emptySet(), setOf(item.key))
        assertEquals(MusicStoreAddState.ADDED, state)
    }

    @Test
    fun aWaitingUpdateReadsUpdateAndWhileItRunsReadsAdding() {
        val item = MusicStoreLogic.item(entry("Glass", id = "glass"))
        val list = listOf(installed("glass", updateVersion = "2.0"))
        assertEquals(MusicStoreAddState.UPDATE, MusicStoreLogic.addState(item, list, emptySet(), emptySet()))
        assertEquals(
            MusicStoreAddState.ADDING,
            MusicStoreLogic.addState(item, list, setOf(MusicStoreLogic.updateKey("glass")), emptySet()),
        )
    }

    @Test
    fun aModuleAddedFromAFileNeverOffersUpdate() {
        val item = MusicStoreLogic.item(entry("Glass", id = "glass"))
        val file = installed("glass", source = MusicModuleSource(MusicModuleSourceType.FILE, fileName = "g.zip"), updateVersion = "2.0")
        assertEquals(MusicStoreAddState.ADDED, MusicStoreLogic.addState(item, listOf(file), emptySet(), emptySet()))
    }

    @Test
    fun aModuleThatNeedsANewerNuvioStillOffersAdd() {
        val item = MusicStoreLogic.item(entry("Future", compat = MusicModuleCompatibility.NEEDS_NEWER_APP))
        assertFalse(item.worksNow)
        assertEquals(MusicStoreAddState.ADD, MusicStoreLogic.addState(item, emptyList(), emptySet(), emptySet()))
    }

    @Test
    fun anEssentialPackIsMatchedByItsIdOrItsProject() {
        val item = MusicStoreLogic.item(pack("Starter-Pack", link = "https://github.com/maker/starter/releases/tag/v1"))
        assertEquals("starter-pack", item.id)
        val byId = listOf(installed("starter-pack"))
        val byProject = listOf(
            installed("x", source = MusicModuleSource(MusicModuleSourceType.GITHUB, url = "https://github.com/maker/starter", owner = "maker", repo = "starter")),
        )
        assertEquals(MusicStoreAddState.ADDED, MusicStoreLogic.addState(item, byId, emptySet(), emptySet()))
        assertEquals(MusicStoreAddState.ADDED, MusicStoreLogic.addState(item, byProject, emptySet(), emptySet()))
        assertNull(MusicStoreLogic.installedFor(item, listOf(installed("unrelated"))))
    }

    @Test
    fun aBatchAddSkipsWhatIsInOrOnItsWay() {
        val a = MusicStoreLogic.item(pack("a"))
        val b = MusicStoreLogic.item(pack("b"))
        val c = MusicStoreLogic.item(pack("c"))
        val toAdd = MusicStoreLogic.toAdd(listOf(a, b, c), listOf(installed("a")), setOf(b.key))
        assertEquals(listOf("c"), toAdd.map { it.id })
    }

    // ---- updates ----

    @Test
    fun updatableListsOnlyModulesWithAFetchableNewerCopyByName() {
        val list = listOf(
            installed("z", name = "Zed", updateVersion = "2"),
            installed("a", name = "alpha", updateVersion = ""),
            installed("none", name = "Quiet"),
            installed("file", name = "Filed", source = MusicModuleSource(MusicModuleSourceType.FILE, fileName = "f.zip"), updateVersion = "3"),
        )
        assertEquals(listOf("alpha", "Zed"), MusicStoreLogic.updatable(list).map { it.name })
    }

    @Test
    fun updateAllLeavesOutWhatIsAlreadyUpdating() {
        val list = listOf(
            installed("a", name = "A", updateVersion = "2"),
            installed("b", name = "B", updateVersion = "2"),
        )
        assertEquals(listOf("a", "b"), MusicStoreLogic.updateAllSelection(list, emptySet()).map { it.id })
        assertEquals(listOf("b"), MusicStoreLogic.updateAllSelection(list, setOf(MusicStoreLogic.updateKey("a"))).map { it.id })
        assertTrue(
            MusicStoreLogic.updateAllSelection(list, setOf(MusicStoreLogic.updateKey("a"), MusicStoreLogic.updateKey("b"))).isEmpty()
        )
    }

    // ---- what the page says about the lists ----

    @Test
    fun theSavedListNoteShowsOnlyForASavedCopyWithSomethingInIt() {
        assertTrue(MusicStoreLogic.showingSavedList(listOf(snapshot(fromCache = true))))
        assertFalse(MusicStoreLogic.showingSavedList(listOf(snapshot(fromCache = false))))
        assertFalse(MusicStoreLogic.showingSavedList(listOf(snapshot(fromCache = true, fetchedAt = null))))
        assertFalse(MusicStoreLogic.showingSavedList(listOf(snapshot(fromCache = true, entries = emptyList()))))
        assertFalse(MusicStoreLogic.showingSavedList(listOf(snapshot(fromCache = true, enabled = false))))
        assertFalse(MusicStoreLogic.showingSavedList(emptyList()))
    }

    @Test
    fun problemsAreListedOnceAndOnlyForEnabledSources() {
        val list = listOf(
            snapshot(problem = MusicModuleProblem.UNREACHABLE),
            snapshot(problem = MusicModuleProblem.UNREACHABLE),
            snapshot(problem = MusicModuleProblem.BAD_CATALOG),
            snapshot(problem = MusicModuleProblem.NOT_HTTPS, enabled = false),
            snapshot(),
        )
        assertEquals(listOf(MusicModuleProblem.UNREACHABLE, MusicModuleProblem.BAD_CATALOG), MusicStoreLogic.problems(list))
    }

    // ---- flairs ----

    @Test
    fun flairColoursFollowTheirWords() {
        assertEquals(MusicStoreTone.BLUE, MusicStoreLogic.toneOf("Hi-Res"))
        assertEquals(MusicStoreTone.BLUE, MusicStoreLogic.toneOf("lossless"))
        assertEquals(MusicStoreTone.GREEN, MusicStoreLogic.toneOf("Must have"))
        assertEquals(MusicStoreTone.AMBER, MusicStoreLogic.toneOf("beta"))
        assertEquals(MusicStoreTone.PINK, MusicStoreLogic.toneOf("minigame"))
        assertEquals(MusicStoreTone.NEUTRAL, MusicStoreLogic.toneOf("anything else"))
    }
}
