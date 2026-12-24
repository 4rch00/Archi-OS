package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicArtistCreditTest {
    @Test
    fun theTopicSuffixIsTakenOff() {
        assertEquals("Marco Giovanni", "Marco Giovanni - Topic".withoutChannelHandles())
        assertEquals("A, B", "A - Topic, B - topic".withoutChannelHandles())
    }

    @Test
    fun handlesGoAfterACommaOrABullet() {
        assertEquals("GENIA", "GENIA • @geniawashere".withoutChannelHandles())
        assertEquals("A", "A, @a".withoutChannelHandles())
    }

    @Test
    fun plainCreditsAreLeftAlone() {
        assertEquals("Jimmy Brown, Rovv & Sweet The Kid", "Jimmy Brown, Rovv & Sweet The Kid".withoutChannelHandles())
        assertEquals("Topic Of Love", "Topic Of Love".withoutChannelHandles())
    }

    @Test
    fun officialChannelsAreShownAsTheirArtist() {
        mapOf(
            "EminemMusic • @eminem" to "Eminem",
            "EminemMusic" to "Eminem",
            "KateBushMusic • @KateBushMusic" to "Kate Bush",
            "OfficialJaggedEdge • @officialjaggededge" to "Jagged Edge",
            "KidTravisOfficial • @KidTravis" to "Kid Travis",
            "RyanLeslieTV • @ryanleslie" to "Ryan Leslie",
            "JRDNmusic • @JRDNmusic" to "JRDN",
            "GesaffelsteinChannel" to "Gesaffelstein",
            "LilWayneVEVO" to "Lil Wayne",
            "DMXVEVO" to "DMX",
            "BrianMcKnightVEVO" to "Brian McKnight",
            "OutKastVEVO" to "OutKast",
            "Justin Park Official • @JustinParkOfficial" to "Justin Park",
            "RAIN's Official Channel • @rainyent" to "RAIN",
            "The Whispers - Official Channel" to "The Whispers",
            "Project Pat Official Youtube Page" to "Project Pat",
        ).forEach { (credit, artist) -> assertEquals(credit, artist, credit.withoutChannelHandles()) }
    }

    @Test
    fun namesThatOnlyLookLikeChannelsStay() {
        listOf(
            "Roxy Music", "Music", "Official", "DaBaby", "JoJo", "NxWorries", "pH-1", "BANGTANTV", "TV", "SisQó",
            "FlipTunesMusic, Miles B., Concepcion", "MUNA", "112 Rebirth TV", "K Camp",
        ).forEach { assertEquals(it, it.withoutChannelHandles()) }
        assertEquals("FlipTunesMusic", "FlipTunesMusic - Topic".withoutChannelHandles())
    }

    @Test
    fun aChannelAndItsArtistCountAsOneArtist() {
        assertEquals(MusicFilters.normalizeArtistName("Eminem"), MusicFilters.normalizeArtistName("EminemMusic • @eminem"))
        assertEquals("Kate Bush", MusicFilters.cleanArtistName("KateBushMusic"))
    }
}
