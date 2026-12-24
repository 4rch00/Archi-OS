package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Look modules: what a manifest may carry, the allowlist, stacking, restoring, and the listener's own values. */
class MusicLookTest {
    private val allowAll: (String) -> Boolean = { true }

    /** [look] is the inside of the manifest's look, written with ' for quotes so it reads easily. */
    private fun parse(look: String, extra: String = ""): MusicLookValues =
        MusicLookParser.parse("""{ "id": "x", "name": "X", "look": { ${look.replace(Char(39), '"')} } $extra }""")

    private fun layer(id: String, values: MusicLookValues) = MusicLookLayer(id, values)

    private fun rgb(argb: Int) = argb and 0x00FFFFFF

    // ---- parsing ----

    @Test
    fun aValidLookIsRead() {
        val v = parse(
            "'accentColor': '#FF6FB5', 'playerStyle': 'TURNTABLE', 'playerSpacing': 'compact', " +
                "'blurLevel': 'low', 'animationSpeed': 1.5, 'cornerScale': 0.5"
        )
        assertEquals(0xFFFF6FB5.toInt(), v.accent)
        assertEquals(LookPlayerStyle.TURNTABLE, v.playerStyle)
        assertEquals(LookSpacing.COMPACT, v.playerSpacing)
        assertEquals(LookBlur.LOW, v.blur)
        assertEquals(1.5f, v.speed)
        assertEquals(0.5f, v.cornerScale)
    }

    @Test
    fun aManifestWithoutALookIsEmpty() {
        assertTrue(MusicLookParser.parse("""{ "id": "x", "name": "X" }""").isEmpty)
        assertTrue(MusicLookParser.parse("not json").isEmpty)
        assertTrue(MusicLookParser.parse("[1, 2]").isEmpty)
        assertTrue(MusicLookParser.parse("""{ "look": "red" }""").isEmpty)
        assertTrue(MusicLookParser.parse("""{ "look": [ { "accentColor": "#FF0000" } ] }""").isEmpty)
    }

    @Test
    fun keysAreMatchedWithoutCaringAboutCase() {
        val v = parse("'ACCENTCOLOR': '#33AAFF', 'PlayerStyle': 'Cover'")
        assertEquals(0xFF33AAFF.toInt(), v.accent)
        assertEquals(LookPlayerStyle.COVER, v.playerStyle)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val v = parse(
            "'homeStyle': 'HOP_IN', 'pureBlack': 'true', 'lyricsMotionStyle': 'MOTION', 'somethingNew': 3, " +
                "'nested': { 'a': 1 }, 'list': [1, 2], 'accentColor': '#33AAFF'",
            extra = """, "accounts": { "token": "x" }, "scripts": "evil.js", "unknownTop": true"""
        )
        assertEquals(MusicLookValues(accent = 0xFF33AAFF.toInt()), v)
    }

    @Test
    fun coloursAreParsedStrictly() {
        assertEquals(0xFF336699.toInt(), MusicLookParser.parseAccent("#336699"))
        assertEquals(0xFF336699.toInt(), MusicLookParser.parseAccent("336699"))
        assertEquals(0xFF336699.toInt(), MusicLookParser.parseAccent("  #336699  "))
        assertEquals(0xFF336699.toInt(), MusicLookParser.parseAccent("#ff336699"))
        listOf(
            "", "#", "red", "#123", "#12345", "#1234567", "#GGGGGG", "#33669Z", "0x336699", "-336699", "+336699",
            "#33 66 99", "#336699;", "#80336699", "#00336699", "rgb(1,2,3)", "#３３６６９９"
        ).forEach { bad -> assertNull("'$bad' must be refused", MusicLookParser.parseAccent(bad)) }
        assertNull(MusicLookParser.parseAccent(null))
    }

    @Test
    fun aTooDarkAccentIsLightenedUntilItCanBeRead() {
        val lifted = MusicLookParser.parseAccent("#000000")
        assertNotNull(lifted)
        assertEquals(0xFF, (lifted!! ushr 24) and 0xFF)
        assertTrue(MusicLookParser.relativeLuminance(rgb(lifted)) >= MusicLookLimits.MIN_ACCENT_LUMINANCE)
        val navy = MusicLookParser.parseAccent("#101040")!!
        assertTrue(MusicLookParser.relativeLuminance(rgb(navy)) >= MusicLookLimits.MIN_ACCENT_LUMINANCE)
        // a readable colour is left exactly as written
        assertEquals(0xFFA78BFA.toInt(), MusicLookParser.parseAccent("#A78BFA"))
    }

    @Test
    fun numbersAreClamped() {
        assertEquals(2f, parse("'cornerScale': 9").cornerScale)
        assertEquals(0f, parse("'cornerScale': -3").cornerScale)
        assertEquals(0.75f, parse("'cornerScale': '0.75'").cornerScale)
        assertEquals(2f, parse("'animationSpeed': 40").speed)
        assertEquals(0.5f, parse("'animationSpeed': 0.1").speed)
        assertEquals(0.5f, parse("'animationSpeed': 0").speed)
    }

    @Test
    fun numbersThatAreNotPlainNumbersAreIgnored() {
        listOf("NaN", "Infinity", "-Infinity", "1e3", "12f", "0x10", "1,5", "", "twelve", "1.2.3", "9999999999").forEach { bad ->
            val v = parse("'cornerScale': '$bad', 'animationSpeed': '$bad'")
            assertNull("'$bad' must not set corners", v.cornerScale)
            assertNull("'$bad' must not set speed", v.speed)
        }
    }

    @Test
    fun mochysCoverRoundingBecomesACornerScale() {
        assertEquals(1f, parse("'thumbnailCornerRadius': '12'").cornerScale)
        assertEquals(0f, parse("'thumbnailCornerRadius': 0").cornerScale)
        assertEquals(2f, parse("'thumbnailCornerRadius': 45").cornerScale)
        // out of Mochy's own range: held to 45, then to the scale limit
        assertEquals(2f, parse("'thumbnailCornerRadius': 500").cornerScale)
        // our own name wins when both are written
        assertEquals(0.5f, parse("'cornerScale': 0.5, 'thumbnailCornerRadius': 45").cornerScale)
    }

    @Test
    fun enumsComeFromAFixedSet() {
        assertEquals(LookPlayerStyle.COVER, parse("'playerStyle': 'flagship'").playerStyle)
        assertEquals(LookPlayerStyle.COVER, parse("'playerStyle': 'CLASSIC'").playerStyle)
        assertNull(parse("'playerStyle': 'IPOD'").playerStyle)
        assertNull(parse("'playerStyle': 'MODULE'").playerStyle)
        assertNull(parse("'playerStyle': 'turntable; rm -rf'").playerStyle)
        assertNull(parse("'playerSpacing': 'roomy'").playerSpacing)
        assertEquals(LookBlur.OFF, parse("'blurLevel': 'off'").blur)
        assertEquals(LookBlur.FULL, parse("'blurLevel': 'FULL'").blur)
        assertNull(parse("'blurLevel': 'extreme'").blur)
    }

    @Test
    fun theOldBlurAndAnimationSwitchesAreRead() {
        assertEquals(LookBlur.OFF, parse("'blur': false").blur)
        assertEquals(LookBlur.OFF, parse("'blur': 'false'").blur)
        assertEquals(LookBlur.FULL, parse("'blur': 'true'").blur)
        assertNull(parse("'blur': 'maybe'").blur)
        assertEquals(0f, parse("'animations': 'false'").speed)
        // animations off wins over a speed
        assertEquals(0f, parse("'animations': false, 'animationSpeed': 2").speed)
        // animations on alone changes nothing
        assertNull(parse("'animations': true").speed)
    }

    @Test
    fun fontPathsMustBeSafeFontFiles() {
        assertEquals("fonts/Sora-Regular.ttf", MusicLookParser.parse("""{ "font": { "regular": "fonts/Sora-Regular.ttf", "bold": "fonts/Sora-Bold.ttf", "scope": "app" } }""").fontPath)
        assertEquals("a.otf", MusicLookParser.parse("""{ "font": "a.otf" }""").fontPath)
        listOf("../a.ttf", "/etc/a.ttf", "fonts/a.exe", "fonts/a.ttf.png", "fonts/", "a", "C:\\\\a.ttf", "fonts\\\\a.ttf", "https://x.example/a.ttf").forEach { bad ->
            assertNull("'$bad' must be refused", MusicLookParser.parse("""{ "font": { "regular": "$bad" } }""").fontPath)
        }
        assertNull(MusicLookParser.parse("""{ "font": { "bold": "fonts/Sora-Bold.ttf" } }""").fontPath)
        assertNull(MusicLookParser.parse("""{ "font": 12 }""").fontPath)
        assertNull(MusicLookParser.parse("""{ "font": [ "a.ttf" ] }""").fontPath)
    }

    @Test
    fun valuesBuiltAnyOtherWayAreClampedToo() {
        val raw = MusicLookValues(
            accent = 0x00000000,
            cornerScale = 50f,
            speed = 99f,
            fontPath = "../x.ttf",
        )
        val clean = raw.sanitized()
        assertEquals(0xFF, (clean.accent!! ushr 24) and 0xFF)
        assertTrue(MusicLookParser.relativeLuminance(rgb(clean.accent!!)) >= MusicLookLimits.MIN_ACCENT_LUMINANCE)
        assertEquals(2f, clean.cornerScale)
        assertEquals(2f, clean.speed)
        assertNull(clean.fontPath)
        assertNull(MusicLookValues(cornerScale = Float.NaN, speed = Float.POSITIVE_INFINITY).sanitized().cornerScale)
        assertNull(MusicLookValues(speed = -1f).sanitized().speed)
        assertEquals(0f, MusicLookValues(speed = 0f).sanitized().speed)
        // the original is untouched
        assertEquals(50f, raw.cornerScale)
    }

    // ---- the allowlist ----

    @Test
    fun everyLookKeyIsOnTheAllowlistAndNoneIsHardDenied() {
        assertEquals(MusicLookField.entries.size, MusicLookKeys.ALL.size)
        MusicLookField.entries.forEach { field ->
            assertTrue(field.settingKey, MusicModulePermissions.mayTouchSetting(field.settingKey, MusicLookKeys.ALL))
            assertFalse(field.settingKey, MusicModulePermissions.isHardDenied(field.settingKey))
        }
        assertEquals(MusicLookKeys.ALL, MusicModulePermissions.cleanSettingsKeys(MusicLookKeys.ALL))
    }

    @Test
    fun theAllowlistDoesNotOpenAnythingElse() {
        listOf(
            "accent", "look", "look/", "settings/accounts", "accounts/look/accent", "music/token", "look/api_token",
            "backup", "modules", "settings/modules", "look/modules", "look/session", "playback/speed", "look/unknown", "",
        ).forEach { key ->
            assertFalse("'$key' must stay closed", MusicModulePermissions.mayTouchSetting(key, MusicLookKeys.ALL))
        }
    }

    @Test
    fun registeringNeverGrantsAHardDeniedKey() {
        val asked = MusicLookKeys.ALL + setOf("accounts/spotify", "look/auth_token", "backup/restore", "settings/modules", "../look/accent", "look/password")
        val granted = MusicModulePermissions.cleanSettingsKeys(asked)
        assertEquals(MusicLookKeys.ALL, granted)
        granted.forEach { assertTrue(MusicModulePermissions.mayTouchSetting(it, granted)) }
        assertFalse(MusicModulePermissions.mayTouchSetting("accounts/spotify", granted))
    }

    @Test
    fun theLookKindIsNamedAndNotCode() {
        assertEquals(MusicModuleKinds.LOOK, MusicModuleKinds.normalize("look"))
        assertEquals(MusicModuleKinds.LOOK, MusicModuleKinds.normalize("Skin"))
        assertFalse(MusicModuleKinds.isCode(MusicModuleKinds.LOOK))
    }

    @Test
    fun aFieldTheAllowlistRefusesIsNeverApplied() {
        val layers = listOf(layer("a", MusicLookValues(accent = 0xFF33AAFF.toInt(), cornerScale = 0.5f, fontPath = "f.ttf")))
        val noAccent: (String) -> Boolean = { it != MusicLookField.ACCENT.settingKey && it != MusicLookField.FONT.settingKey }
        val overlay = MusicLookResolver.resolve(layers, noAccent)
        assertNull(overlay.values.accent)
        assertNull(overlay.font)
        assertNull(overlay.values.fontPath)
        assertEquals(0.5f, overlay.values.cornerScale)
        assertEquals(listOf(MusicLookField.CORNERS), overlay.changed)
        val nothing = MusicLookResolver.resolve(layers) { false }
        assertTrue(nothing.values.isEmpty)
        assertTrue(nothing.changed.isEmpty())
    }

    // ---- stacking ----

    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF3366FF.toInt()

    @Test
    fun theLaterModuleWinsPerField() {
        val a = layer("a", MusicLookValues(accent = red, cornerScale = 0.5f, playerStyle = LookPlayerStyle.TURNTABLE))
        val b = layer("b", MusicLookValues(accent = blue, blur = LookBlur.OFF))
        val overlay = MusicLookResolver.resolve(listOf(a, b), allowAll)
        assertEquals(blue, overlay.values.accent)
        assertEquals(0.5f, overlay.values.cornerScale)
        assertEquals(LookPlayerStyle.TURNTABLE, overlay.values.playerStyle)
        assertEquals(LookBlur.OFF, overlay.values.blur)
        assertEquals(
            listOf(MusicLookField.ACCENT, MusicLookField.CORNERS, MusicLookField.BLUR, MusicLookField.PLAYER_STYLE),
            overlay.changed
        )
    }

    @Test
    fun reorderingChangesTheWinner() {
        val a = layer("a", MusicLookValues(accent = red))
        val b = layer("b", MusicLookValues(accent = blue))
        assertEquals(blue, MusicLookResolver.resolve(listOf(a, b), allowAll).values.accent)
        assertEquals(red, MusicLookResolver.resolve(listOf(b, a), allowAll).values.accent)
    }

    @Test
    fun theFontComesFromTheLastModuleThatBringsOne() {
        val a = layer("a", MusicLookValues(fontPath = "fonts/a.ttf"))
        val b = layer("b", MusicLookValues(accent = blue))
        val c = layer("c", MusicLookValues(fontPath = "fonts/c.otf"))
        assertEquals(MusicLookFontRef("c", "fonts/c.otf"), MusicLookResolver.resolve(listOf(a, b, c), allowAll).font)
        // c off: a's font is back, b is not a font module
        assertEquals(MusicLookFontRef("a", "fonts/a.ttf"), MusicLookResolver.resolve(listOf(a, b), allowAll).font)
        assertNull(MusicLookResolver.resolve(listOf(b), allowAll).font)
    }

    @Test
    fun aLookThatSetsNothingChangesNothing() {
        val overlay = MusicLookResolver.resolve(listOf(layer("a", MusicLookValues())), allowAll)
        assertEquals(MusicLookOverlay.EMPTY.values, overlay.values)
        assertTrue(overlay.changed.isEmpty())
        assertEquals(MusicLookOverlay.EMPTY, MusicLookResolver.resolve(emptyList(), allowAll))
    }

    @Test
    fun theResolverClampsWhatItIsGiven() {
        val overlay = MusicLookResolver.resolve(
            listOf(layer("a", MusicLookValues(cornerScale = 10f, speed = 10f))),
            allowAll
        )
        assertEquals(2f, overlay.values.cornerScale)
        assertEquals(2f, overlay.values.speed)
    }

    // ---- restoring and the listener's own values ----

    private val own = MusicLookUserValues(
        playerStyle = LookPlayerStyle.COVER,
        playerSpacing = LookSpacing.COMFORTABLE,
        blur = LookBlur.LOW,
        speed = 0.5f,
        accent = 0xFF00AA00.toInt(),
        cornerScale = 1f,
    )

    @Test
    fun withNoLookTheListenersOwnValuesAreUsed() {
        val e = MusicLookResolver.effective(own, MusicLookOverlay.EMPTY)
        assertEquals(own.playerStyle, e.playerStyle)
        assertEquals(own.playerSpacing, e.playerSpacing)
        assertEquals(own.blur, e.blur)
        assertEquals(own.speed, e.speed)
        assertEquals(own.accent, e.accent)
        assertEquals(own.cornerScale, e.cornerScale)
        assertNull(e.font)
    }

    @Test
    fun aLookOnlyChangesTheFieldsItSets() {
        val overlay = MusicLookResolver.resolve(listOf(layer("a", MusicLookValues(accent = red, cornerScale = 0f))), allowAll)
        val e = MusicLookResolver.effective(own, overlay)
        assertEquals(red, e.accent)
        assertEquals(0f, e.cornerScale)
        assertEquals(own.playerStyle, e.playerStyle)
        assertEquals(own.blur, e.blur)
        assertEquals(own.speed, e.speed)
    }

    @Test
    fun switchingLooksOffGivesEverythingBack() {
        val a = layer("a", MusicLookValues(accent = red, cornerScale = 0.4f, blur = LookBlur.OFF, speed = 2f, playerStyle = LookPlayerStyle.TURNTABLE, playerSpacing = LookSpacing.COMPACT, fontPath = "f.ttf"))
        val b = layer("b", MusicLookValues(accent = blue))

        val both = MusicLookResolver.effective(own, MusicLookResolver.resolve(listOf(a, b), allowAll))
        assertEquals(blue, both.accent)
        assertEquals(LookPlayerStyle.TURNTABLE, both.playerStyle)

        // b off: a's accent returns, computed again from the listener's value, not from b
        val onlyA = MusicLookResolver.effective(own, MusicLookResolver.resolve(listOf(a), allowAll))
        assertEquals(red, onlyA.accent)

        // a off too: all of it is the listener's own again, including the font and the accent
        val none = MusicLookResolver.effective(own, MusicLookResolver.resolve(emptyList(), allowAll))
        assertEquals(MusicLookResolver.effective(own, MusicLookOverlay.EMPTY), none)
        assertEquals(own.accent, none.accent)
        assertEquals(own.playerStyle, none.playerStyle)
        assertEquals(own.playerSpacing, none.playerSpacing)
        assertEquals(own.blur, none.blur)
        assertEquals(own.speed, none.speed)
        assertEquals(own.cornerScale, none.cornerScale)
        assertNull(none.font)
    }

    @Test
    fun disablingEveryLookIsTheSameAsNeverHavingOne() {
        val layers = listOf(layer("a", MusicLookValues(accent = red, speed = 0f)), layer("b", MusicLookValues(blur = LookBlur.OFF)))
        val on = MusicLookResolver.effective(own, MusicLookResolver.resolve(layers, allowAll))
        assertFalse(on == MusicLookResolver.effective(own, MusicLookOverlay.EMPTY))
        // what disableAll does: no enabled layer is left
        val off = MusicLookResolver.effective(own, MusicLookResolver.resolve(layers.filter { false }, allowAll))
        assertEquals(MusicLookResolver.effective(own, MusicLookOverlay.EMPTY), off)
    }

    @Test
    fun theListenersOwnValuesAreNeverOverwritten() {
        val before = own.copy()
        val layers = listOf(
            layer("a", MusicLookValues(accent = red, cornerScale = 0f, blur = LookBlur.OFF, speed = 0f, playerStyle = LookPlayerStyle.TURNTABLE)),
            layer("b", MusicLookValues(accent = blue, playerSpacing = LookSpacing.COMPACT)),
        )
        repeat(3) { MusicLookResolver.effective(own, MusicLookResolver.resolve(layers, allowAll)) }
        MusicLookResolver.effective(own, MusicLookResolver.resolve(layers.reversed(), allowAll))
        MusicLookResolver.effective(own, MusicLookResolver.resolve(emptyList(), allowAll))
        assertEquals(before, own)
        // the layers are untouched too
        assertEquals(red, layers[0].values.accent)
        assertEquals(blue, layers[1].values.accent)
    }

    @Test
    fun theListenersChangeWhileALookIsOnIsKeptWhenItGoesOff() {
        val overlay = MusicLookResolver.resolve(listOf(layer("a", MusicLookValues(playerStyle = LookPlayerStyle.TURNTABLE))), allowAll)
        // the listener picks Turntable themselves while the look (also Turntable) is on, then the look goes off
        val ownChanged = own.copy(playerStyle = LookPlayerStyle.TURNTABLE)
        assertEquals(LookPlayerStyle.TURNTABLE, MusicLookResolver.effective(ownChanged, overlay).playerStyle)
        assertEquals(LookPlayerStyle.TURNTABLE, MusicLookResolver.effective(ownChanged, MusicLookOverlay.EMPTY).playerStyle)
        // and a choice they make while another look is on is theirs, not the look's, once it is off
        val cover = own.copy(playerStyle = LookPlayerStyle.COVER)
        assertEquals(LookPlayerStyle.TURNTABLE, MusicLookResolver.effective(cover, overlay).playerStyle)
        assertEquals(LookPlayerStyle.COVER, MusicLookResolver.effective(cover, MusicLookOverlay.EMPTY).playerStyle)
    }

    @Test
    fun theSummaryListsTheChangedFieldsInOrder() {
        val overlay = MusicLookResolver.resolve(
            listOf(layer("a", MusicLookValues(cornerScale = 1.2f, accent = red))),
            allowAll
        )
        assertEquals(listOf(MusicLookField.ACCENT, MusicLookField.CORNERS), overlay.changed)
    }
}
