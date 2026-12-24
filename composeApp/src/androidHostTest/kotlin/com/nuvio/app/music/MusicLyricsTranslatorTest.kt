// Adapted from Mochy Music's translation tests (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class MusicLyricsTranslatorTest {

    private fun request(
        provider: LyricsTranslationProvider = LyricsTranslationProvider.OPENAI,
        model: String = "gpt-4o-mini",
    ) = LyricsTranslationRequest(
        provider = provider,
        apiKey = "test-key",
        model = model,
        endpoint = "",
        targetLanguage = "fr",
        mode = LyricsTranslationMode.TRANSLATE,
        customPrompt = "",
    )

    @Test
    fun parsesAPlainJsonArray() {
        assertEquals(listOf("a", "b"), parseLineArray("[\"a\",\"b\"]", 2))
    }

    @Test
    fun toleratesACodeFenceAndWordsAroundTheArray() {
        assertEquals(listOf("a", "b"), parseLineArray("```json\n[\"a\",\"b\"]\n```", 2))
        assertEquals(listOf("a", ""), parseLineArray("Here you go: [\"a\", \"\"]", 2))
    }

    @Test
    fun nullElementsBecomeEmptyLines() {
        assertEquals(listOf("a", ""), parseLineArray("[\"a\", null]", 2))
    }

    @Test
    fun rejectsAWrongLineCount() {
        assertNull(parseLineArray("[\"a\"]", 2))
        assertNull(parseLineArray("[\"a\",\"b\",\"c\"]", 2))
    }

    @Test
    fun rejectsAReplyWithNoArray() {
        assertNull(parseLineArray("sorry, no", 1))
    }

    @Test
    fun readsGoogleLinesBackOnTheMarker() {
        val body = """[[["Hola\n@@@\nMundo","Hello\n@@@\nWorld",null,null,1]],null,"en"]"""
        assertEquals(listOf("Hola", "Mundo"), parseGoogleResponse(body, 2))
        assertNull(parseGoogleResponse(body, 3))
    }

    @Test
    fun batchesStayWithinTheBudgetAndCoverEveryLine() {
        val lines = List(5) { "x".repeat(10) }
        assertEquals(listOf(0..1, 2..3, 4..4), LyricsTranslationBatches.plan(lines, 25, 10))
        assertEquals(listOf(0..0, 1..1, 2..2), LyricsTranslationBatches.plan(lines.take(3), 100, 1))
        assertEquals(emptyList<IntRange>(), LyricsTranslationBatches.plan(emptyList(), 100, 10))
    }

    @Test
    fun promptCarriesTheLineCountAndLanguage() {
        val prompt = LyricsTranslationPrompts.build(
            LyricsTranslationMode.TRANSLATE,
            "French",
            listOf("a", "b", "c"),
            "",
        )
        assertTrue(prompt.system.contains("exactly 3 items"))
        assertTrue(prompt.user.contains("French"))
        assertTrue(prompt.user.contains("Lines (3)"))
        assertFalse(prompt.user.contains("Extra instructions"))
    }

    @Test
    fun customPromptIsAddedAfterTheTask() {
        val prompt = LyricsTranslationPrompts.build(
            LyricsTranslationMode.ROMANIZE,
            "English",
            listOf("a"),
            "keep slang",
        )
        assertTrue(prompt.user.contains("Latin letters"))
        assertTrue(prompt.user.contains("Extra instructions"))
        assertTrue(prompt.user.endsWith("keep slang"))
    }

    @Test
    fun customEndpointGetsTheChatPath() {
        assertEquals(
            "http://192.168.1.20:8080/v1/chat/completions",
            LyricsEndpoints.chatUrl(LyricsTranslationProvider.CUSTOM, "http://192.168.1.20:8080/v1")?.toString(),
        )
        assertEquals(
            "https://example.com/v1/chat/completions",
            LyricsEndpoints.chatUrl(LyricsTranslationProvider.CUSTOM, "https://example.com/v1/chat/completions")?.toString(),
        )
        assertNull(LyricsEndpoints.chatUrl(LyricsTranslationProvider.CUSTOM, ""))
    }

    @Test
    fun plainHttpIsOnlyAllowedOnThisDeviceOrTheHomeNetwork() {
        assertNull(LyricsEndpoints.chatUrl(LyricsTranslationProvider.CUSTOM, "http://example.com/v1"))
        assertTrue(LyricsEndpoints.allowsUrl("http://192.168.1.20:11434".toHttpUrl()))
        assertTrue(LyricsEndpoints.allowsUrl("http://localhost:11434".toHttpUrl()))
        assertTrue(LyricsEndpoints.allowsUrl("https://api.openai.com".toHttpUrl()))
        assertNotEquals(
            null,
            LyricsEndpoints.chatUrl(LyricsTranslationProvider.OLLAMA, ""),
        )
    }

    @Test
    fun deepLUsesItsOwnLanguageCodes() {
        assertEquals("EN-US", deepLTargetCode("en"))
        assertEquals("PT-BR", deepLTargetCode("pt"))
        assertEquals("FR", deepLTargetCode("fr"))
        assertEquals("ZH", deepLTargetCode("zh-CN"))
        assertEquals("ZH-HANT", deepLTargetCode("zh-TW"))
    }

    @Test
    fun cacheKeyChangesWithTheModelButNotTheRun() {
        val source = "hash"
        val first = LyricsTranslationCache.keyFor("song", request(model = "gpt-4o-mini"), source)
        assertEquals(first, LyricsTranslationCache.keyFor("song", request(model = "gpt-4o-mini"), source))
        assertNotEquals(first, LyricsTranslationCache.keyFor("song", request(model = "gpt-4.1"), source))
        assertNotEquals(first, LyricsTranslationCache.keyFor("other", request(model = "gpt-4o-mini"), source))
    }

    @Test
    fun languageNamesAndDefaults() {
        assertEquals("French", LyricsTranslationLanguages.nameOf("fr"))
        assertEquals("xx", LyricsTranslationLanguages.nameOf("xx"))
        assertEquals("ko", LyricsTranslationLanguages.defaultFor(Locale("ko", "KR")))
        assertEquals("zh-CN", LyricsTranslationLanguages.defaultFor(Locale("zh")))
        assertEquals("en", LyricsTranslationLanguages.defaultFor(Locale("sw")))
    }

    @Test
    fun readingsDefaultOnlyForKoreanLocale() {
        assertTrue(LyricsTranslationSettings.defaults(Locale("ko", "KR")).readingsEnabled)
        assertFalse(LyricsTranslationSettings.defaults(Locale.US).readingsEnabled)
    }

    @Test
    fun translationSignatureChangesWithTheService() {
        val base = LyricsTranslationSettings.defaults(Locale.US)
        val other = base.copy(provider = LyricsTranslationProvider.DEEPL)
        assertNotEquals(base.translationSignature(), other.translationSignature())
        assertEquals(
            base.translationSignature(),
            base.copy(readingsEnabled = true).translationSignature(),
        )
    }
}
