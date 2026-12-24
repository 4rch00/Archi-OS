package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAccountsLogicTest {

    private fun engine(
        name: String? = "Sam",
        email: String? = "sam@example.com",
        pageId: String? = null,
        channel: String? = null,
        selected: Boolean = false
    ) = MusicEngineAccount(
        name = name,
        email = email,
        pageId = pageId,
        channel = channel,
        avatarUrl = null,
        selected = selected
    )

    private fun song(id: String) = StoredSong(videoId = id, title = "T $id", artist = "A")

    private fun reconcile(
        registry: MusicAccountRegistry,
        vararg accounts: MusicEngineAccount,
        now: Long = 1_000L
    ) = MusicAccountsLogic.reconcile(registry, accounts.toList(), now)

    // ---------- migration ----------

    @Test
    fun theOneExistingAccountBecomesAccountOne() {
        val result = reconcile(MusicAccountRegistry(), engine(selected = true))
        assertEquals(listOf("a1"), result.registry.records.map { it.id })
        assertEquals("a1", result.activeId)
        assertEquals(2, result.registry.nextSeq)
        assertEquals("sam@example.com", result.registry.records.single().email)
    }

    @Test
    fun theSelectedAccountIsNumberOneEvenWhenListedLater() {
        val other = engine(name = "Kim", email = "kim@example.com")
        val chosen = engine(name = "Sam", email = "sam@example.com", selected = true)
        val result = reconcile(MusicAccountRegistry(), other, chosen)
        assertEquals("a1", result.matches[1].record.id)
        assertEquals("a2", result.matches[0].record.id)
        assertEquals("a1", result.activeId)
    }

    @Test
    fun nothingSignedInLeavesTheRegistryEmpty() {
        val result = reconcile(MusicAccountRegistry())
        assertTrue(result.registry.records.isEmpty())
        assertNull(result.activeId)
        assertEquals(1, result.registry.nextSeq)
    }

    // ---------- matching and stable ids ----------

    @Test
    fun idsSurviveARestartAndAReorder() {
        val first = reconcile(
            MusicAccountRegistry(),
            engine(name = "Sam", email = "sam@example.com", selected = true),
            engine(name = "Kim", email = "kim@example.com")
        )
        val again = MusicAccountsLogic.reconcile(
            first.registry,
            listOf(
                engine(name = "Kim", email = "kim@example.com", selected = true),
                engine(name = "Sam", email = "sam@example.com")
            ),
            now = 2_000L
        )
        assertEquals("a2", again.matches[0].record.id)
        assertEquals("a1", again.matches[1].record.id)
        assertEquals("a2", again.activeId)
        assertEquals(2, again.registry.records.size)
    }

    @Test
    fun aChangedProfileNameKeepsTheAccountWhenTheEmailMatches() {
        val first = reconcile(MusicAccountRegistry(), engine(name = "Sam", selected = true))
        val again = MusicAccountsLogic.reconcile(first.registry, listOf(engine(name = "Samuel", selected = true)), 5L)
        assertEquals("a1", again.activeId)
        assertEquals("Samuel", again.registry.records.single().name)
        assertEquals(1, again.registry.records.size)
    }

    @Test
    fun aBrandAccountIsNeverTheMainAccountOfTheSameLogin() {
        val result = reconcile(
            MusicAccountRegistry(),
            engine(name = "Sam", email = "sam@example.com", selected = true),
            engine(name = "Sam Music", email = "sam@example.com", pageId = "page-1")
        )
        assertEquals(2, result.registry.records.size)
        assertNotEquals(result.matches[0].record.id, result.matches[1].record.id)
        // And they stay apart the next time too.
        val again = MusicAccountsLogic.reconcile(
            result.registry,
            listOf(
                engine(name = "Sam Music", email = "sam@example.com", pageId = "page-1", selected = true),
                engine(name = "Sam", email = "sam@example.com")
            ),
            10L
        )
        assertEquals("a2", again.matches[0].record.id)
        assertEquals("a1", again.matches[1].record.id)
    }

    @Test
    fun aMissingEmailFallsBackToTheName() {
        val first = reconcile(MusicAccountRegistry(), engine(name = "Sam", email = "sam@example.com", selected = true))
        val again = MusicAccountsLogic.reconcile(
            first.registry,
            listOf(engine(name = "Sam", email = null, selected = true)),
            3L
        )
        assertEquals("a1", again.activeId)
        assertEquals(1, again.registry.records.size)
        // The e-mail already known is not forgotten.
        assertEquals("sam@example.com", again.registry.records.single().email)
    }

    @Test
    fun twoPeopleWithTheSameNameAreTwoAccountsWhenTheirEmailsDiffer() {
        val result = reconcile(
            MusicAccountRegistry(),
            engine(name = "Sam", email = "sam1@example.com", selected = true),
            engine(name = "Sam", email = "sam2@example.com")
        )
        assertEquals(2, result.registry.records.size)
    }

    @Test
    fun aNewAccountGetsTheNextIdAndNoIdIsReused() {
        var registry = reconcile(MusicAccountRegistry(), engine(selected = true)).registry
        registry = MusicAccountsLogic.reconcile(
            registry,
            listOf(engine(selected = true), engine(name = "Kim", email = "kim@example.com")),
            2L
        ).registry
        assertEquals(listOf("a1", "a2"), registry.records.map { it.id })
        registry = MusicAccountsLogic.afterRemoval(registry, "a2", successorId = "a1")
        val added = MusicAccountsLogic.reconcile(
            registry,
            listOf(engine(selected = true), engine(name = "Lee", email = "lee@example.com")),
            3L
        )
        assertEquals("a3", added.matches[1].record.id)
    }

    @Test
    fun anAccountTheEngineHasNotLoadedYetIsKeptForWhenItReturns() {
        val first = reconcile(MusicAccountRegistry(), engine(selected = true))
        val empty = MusicAccountsLogic.reconcile(first.registry, emptyList(), 2L)
        assertEquals(1, empty.registry.records.size)
        assertTrue(empty.matches.isEmpty())
        assertNull(empty.activeId)
        val back = MusicAccountsLogic.reconcile(empty.registry, listOf(engine(selected = true)), 3L)
        assertEquals("a1", back.activeId)
        assertEquals(1, back.registry.records.size)
    }

    @Test
    fun aLabelSurvivesReconciling() {
        val first = reconcile(MusicAccountRegistry(), engine(selected = true))
        val named = MusicAccountsLogic.withLabel(first.registry, "a1", "  Work  ")!!
        val again = MusicAccountsLogic.reconcile(named, listOf(engine(selected = true)), 2L)
        assertEquals("Work", again.registry.records.single().label)
    }

    // ---------- active account ----------

    @Test
    fun noSelectedAccountMeansNoActiveAccount() {
        val result = reconcile(MusicAccountRegistry(), engine(selected = false))
        assertNull(result.activeId)
    }

    @Test
    fun successorIsTheMostRecentlyUsedElseTheFirstListed() {
        val matches = listOf(
            MusicAccountMatch(MusicAccountRecord("a1", lastActiveAt = 10L), engine(), 0),
            MusicAccountMatch(MusicAccountRecord("a2", lastActiveAt = 50L), engine(), 1),
            MusicAccountMatch(MusicAccountRecord("a3", lastActiveAt = 20L), engine(), 2)
        )
        assertEquals("a2", MusicAccountsLogic.pickSuccessor(matches)!!.record.id)
        assertEquals("a3", MusicAccountsLogic.pickSuccessor(matches, excludeId = "a2")!!.record.id)
        val untouched = matches.map { it.copy(record = it.record.copy(lastActiveAt = 0L)) }
        assertEquals("a1", MusicAccountsLogic.pickSuccessor(untouched)!!.record.id)
        assertNull(MusicAccountsLogic.pickSuccessor(emptyList()))
        assertNull(MusicAccountsLogic.pickSuccessor(matches.take(1), excludeId = "a1"))
    }

    // ---------- names ----------

    @Test
    fun theUsersLabelBeatsYouTubesName() {
        val record = MusicAccountRecord("a1", label = "Work", name = "Sam", email = "sam@example.com")
        val info = MusicAccountsLogic.info(record, engine(), position = 1, active = true, fallback = "Account 1")
        assertEquals("Work", info.label)
        assertTrue(info.customLabel)
        assertTrue(info.active)
        // The real name is still there to tell accounts apart.
        assertEquals("sam@example.com", info.detail)
    }

    @Test
    fun theDetailLineSkipsWhatTheLabelAlreadySays() {
        val record = MusicAccountRecord("a1", name = "Sam", email = "sam@example.com")
        val info = MusicAccountsLogic.info(record, engine(name = "Sam"), 1, false, "Account 1")
        assertEquals("Sam", info.label)
        assertEquals("sam@example.com", info.detail)
        val mailOnly = MusicAccountsLogic.info(
            MusicAccountRecord("a2", email = "kim@example.com"),
            engine(name = null, email = "kim@example.com"),
            2, false, "Account 2"
        )
        assertEquals("kim@example.com", mailOnly.label)
        assertNull(mailOnly.detail)
    }

    @Test
    fun anAccountWithNoDetailsIsCalledAccountN() {
        val info = MusicAccountsLogic.info(
            MusicAccountRecord("a3"),
            engine(name = null, email = null),
            position = 3,
            active = false,
            fallback = "Account 3"
        )
        assertEquals("Account 3", info.label)
        assertNull(info.detail)
    }

    @Test
    fun labelsAreTrimmedCutAndBlankClears() {
        assertEquals("Work", MusicAccountsLogic.normalizeLabel("  Work "))
        assertNull(MusicAccountsLogic.normalizeLabel("   "))
        assertEquals(MusicAccountsLogic.MAX_LABEL_LENGTH, MusicAccountsLogic.normalizeLabel("x".repeat(100))!!.length)
        val registry = MusicAccountRegistry(records = listOf(MusicAccountRecord("a1", label = "Work")))
        assertEquals(null, MusicAccountsLogic.withLabel(registry, "a1", "")!!.records.single().label)
        assertNull(MusicAccountsLogic.withLabel(registry, "missing", "x"))
        assertSame(registry, MusicAccountsLogic.withLabel(registry, "a1", "Work"))
    }

    @Test
    fun theAvatarInitialIsTheFirstLetterUppercased() {
        assertEquals("S", MusicAccountsLogic.initialOf("sam"))
        assertEquals("K", MusicAccountsLogic.initialOf("  kim@example.com"))
        assertEquals("3", MusicAccountsLogic.initialOf("3rd"))
        assertEquals("?", MusicAccountsLogic.initialOf("  "))
        assertEquals("?", MusicAccountsLogic.initialOf("..."))
    }

    // ---------- keying ----------

    @Test
    fun cacheKeysNeverCollideBetweenAccountsOrScopes() {
        val keys = setOf(
            MusicAccountsLogic.cacheKey("groups", "a1"),
            MusicAccountsLogic.cacheKey("groups", "a2"),
            MusicAccountsLogic.cacheKey("groups", null),
            MusicAccountsLogic.cacheKey("shelves", "a1")
        )
        assertEquals(4, keys.size)
        assertEquals("groups:none", MusicAccountsLogic.cacheKey("groups", null))
    }

    @Test
    fun theShareKeyIsStableAcrossDevicesAndHidesTheEmail() {
        val a = MusicAccountRecord("a1", email = "Sam@Example.com")
        val b = MusicAccountRecord("a7", email = "sam@example.com", name = "Other name")
        val keyA = MusicAccountsLogic.shareKey(a)
        assertNotNull(keyA)
        assertEquals(keyA, MusicAccountsLogic.shareKey(b))
        assertEquals(16, keyA!!.length)
        assertFalse(keyA.contains("sam"))
        assertNotEquals(keyA, MusicAccountsLogic.shareKey(MusicAccountRecord("a2", email = "kim@example.com")))
        // A brand account of the same login has its own key.
        assertNotEquals(keyA, MusicAccountsLogic.shareKey(MusicAccountRecord("a3", email = "sam@example.com", pageId = "p1")))
        assertNull(MusicAccountsLogic.shareKey(MusicAccountRecord("a4")))
    }

    @Test
    fun syncedLikesNeverCrossBetweenAccounts() {
        // Tagged for another account: refused, however many accounts there are.
        assertFalse(MusicAccountsLogic.acceptSyncedLikes("other", "mine", accountCount = 1))
        assertFalse(MusicAccountsLogic.acceptSyncedLikes("other", "mine", accountCount = 3))
        // Tagged for this one: accepted.
        assertTrue(MusicAccountsLogic.acceptSyncedLikes("mine", "mine", accountCount = 3))
        // Nobody has claimed the list yet: a tagged list is welcome.
        assertTrue(MusicAccountsLogic.acceptSyncedLikes("other", null, accountCount = 0))
        // Untagged (an older build): fine for one account, refused once there are several.
        assertTrue(MusicAccountsLogic.acceptSyncedLikes(null, "mine", accountCount = 1))
        assertTrue(MusicAccountsLogic.acceptSyncedLikes("", null, accountCount = 0))
        assertFalse(MusicAccountsLogic.acceptSyncedLikes(null, "mine", accountCount = 2))
    }

    // ---------- liked songs ----------

    @Test
    fun theLikedListStaysPutWhenItsOwnerIsActiveOrNobodyIs() {
        assertNull(MusicAccountsLogic.planLikesSwap("a1", "a1"))
        assertNull(MusicAccountsLogic.planLikesSwap("a1", null))
        assertNull(MusicAccountsLogic.planLikesSwap(null, null))
    }

    @Test
    fun anUnclaimedLikedListJoinsTheFirstAccountThatSignsIn() {
        val plan = MusicAccountsLogic.planLikesSwap(null, "a1")!!
        assertNull(plan.saveLiveTo)
        assertEquals("a1", plan.loadFrom)
        assertTrue(plan.mergeLive)
        val live = listOf(song("x"), song("y"))
        // No saved list yet: the live one is kept whole.
        assertEquals(listOf("x", "y"), MusicAccountsLogic.likesAfterSwap(plan, live, null).map { it.videoId })
        // A returning account's saved list comes first, the unclaimed hearts are added, no duplicates.
        val stored = listOf(song("y"), song("z"))
        assertEquals(listOf("y", "z", "x"), MusicAccountsLogic.likesAfterSwap(plan, live, stored).map { it.videoId })
    }

    @Test
    fun switchingSavesTheOldListAndLoadsTheNewOneWithoutMixing() {
        val plan = MusicAccountsLogic.planLikesSwap("a1", "a2")!!
        assertEquals("a1", plan.saveLiveTo)
        assertEquals("a2", plan.loadFrom)
        assertFalse(plan.mergeLive)
        val live = listOf(song("mine1"), song("mine2"))
        // A brand-new account starts empty: nothing of account 1 leaks in.
        assertTrue(MusicAccountsLogic.likesAfterSwap(plan, live, null).isEmpty())
        // A known account gets exactly its own list.
        val stored = listOf(song("theirs"))
        assertEquals(listOf("theirs"), MusicAccountsLogic.likesAfterSwap(plan, live, stored).map { it.videoId })
    }

    @Test
    fun removingTheOwnerHandsTheListToTheSuccessor() {
        val registry = MusicAccountRegistry(
            records = listOf(MusicAccountRecord("a1"), MusicAccountRecord("a2")),
            nextSeq = 3,
            likesOwner = "a1",
            activeId = "a1"
        )
        val after = MusicAccountsLogic.afterRemoval(registry, "a1", successorId = "a2")
        // the record stays, so the account finds its playlists when it signs in again
        assertEquals(listOf("a1", "a2"), after.records.map { it.id })
        assertEquals("a2", after.likesOwner)
        assertEquals("a2", after.activeId)
        assertEquals(3, after.nextSeq)
    }

    @Test
    fun removingTheLastAccountKeepsItsLikesForItAlone() {
        val registry = MusicAccountRegistry(
            records = listOf(MusicAccountRecord("a1")),
            nextSeq = 2,
            likesOwner = "a1",
            activeId = "a1"
        )
        val after = MusicAccountsLogic.afterRemoval(registry, "a1", successorId = null)
        assertEquals("a1", after.likesOwner)
        assertNull(after.activeId)
        // another account signing in next starts with its own list
        val plan = MusicAccountsLogic.planLikesSwap(after.likesOwner, "a2")!!
        assertEquals("a1", plan.saveLiveTo)
        assertTrue(MusicAccountsLogic.likesAfterSwap(plan, listOf(song("x")), null).isEmpty())
    }

    @Test
    fun aRemovedAccountIsItselfAgainWhenItSignsBackIn() {
        val first = reconcile(MusicAccountRegistry(), engine(selected = true)).registry
        val removed = MusicAccountsLogic.afterRemoval(first, "a1", successorId = null)
        val other = reconcile(removed, engine(name = "Lee", email = "lee@example.com", selected = true))
        assertEquals("a2", other.activeId)
        val back = reconcile(other.registry, engine(selected = true))
        assertEquals("a1", back.activeId)
    }

    @Test
    fun aSignInWithoutANameYetKeepsItsIdOnceItHasOne() {
        val first = reconcile(MusicAccountRegistry(), engine(selected = true)).registry
        val unnamed = MusicEngineAccount(null, null, null, null, null, selected = true)
        val new = reconcile(first, unnamed)
        assertEquals("a2", new.activeId)
        assertEquals("a2", reconcile(new.registry, unnamed).activeId)
        val named = reconcile(new.registry, engine(name = "Lee", email = "lee@example.com", selected = true))
        assertEquals("a2", named.activeId)
        // but an account already known is recognized as itself
        assertEquals("a1", reconcile(new.registry, engine(selected = true)).activeId)
    }

    @Test
    fun removingAnotherAccountDoesNotTouchTheOwnerOrTheActiveAccount() {
        val registry = MusicAccountRegistry(
            records = listOf(MusicAccountRecord("a1"), MusicAccountRecord("a2")),
            nextSeq = 3,
            likesOwner = "a1",
            activeId = "a1"
        )
        val after = MusicAccountsLogic.afterRemoval(registry, "a2", successorId = "a1")
        assertEquals(listOf("a1", "a2"), after.records.map { it.id })
        assertEquals("a1", after.likesOwner)
        assertEquals("a1", after.activeId)
    }

    // ---------- storage ----------

    @Test
    fun theRegistryRoundTripsAndNeverHoldsASecret() {
        val registry = MusicAccountRegistry(
            records = listOf(
                MusicAccountRecord("a1", label = "Work", name = "Sam", email = "sam@example.com", lastActiveAt = 9L),
                MusicAccountRecord("a2", pageId = "p1", channel = "Sam Music")
            ),
            nextSeq = 3,
            likesOwner = "a2",
            activeId = "a1"
        )
        val raw = MusicAccountsLogic.encode(registry)
        assertEquals(registry, MusicAccountsLogic.decode(raw))
        assertFalse(raw.contains("token", ignoreCase = true))
        assertFalse(raw.contains("cookie", ignoreCase = true))
    }

    @Test
    fun aDamagedRegistryReadsAsEmptyAndTheCounterStaysAheadOfEveryId() {
        assertEquals(MusicAccountRegistry(), MusicAccountsLogic.decode(null))
        assertEquals(MusicAccountRegistry(), MusicAccountsLogic.decode(""))
        assertEquals(MusicAccountRegistry(), MusicAccountsLogic.decode("{not json"))
        val behind = MusicAccountsLogic.encode(
            MusicAccountRegistry(records = listOf(MusicAccountRecord("a4")), nextSeq = 2)
        )
        assertEquals(5, MusicAccountsLogic.decode(behind).nextSeq)
    }
}
