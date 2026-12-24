// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import android.icu.text.Transliterator
import java.text.Normalizer
import java.util.EnumMap

/** The script most of a lyric line is written in, as far as choosing a reading goes. */
internal enum class ReadingScript { LATIN, KANA, HAN, HANGUL, OTHER, UNKNOWN }

/** How Japanese and Chinese readings are written: Latin letters, or the sound of them in Hangul. Korean is always romanized in Latin letters. */
internal enum class ReadingStyle { LATIN, HANGUL }

/**
 * Readings for lyric lines, shown under the line the way the lyrics page shows translations.
 *
 * Korean lines get Revised Romanization. Japanese kana lines get romaji, and Chinese lines get
 * pinyin. Kana lines with kanji in them get no reading: turning kanji into their Japanese sound
 * needs a dictionary, which this app does not bundle, so those lines stay without one.
 */
internal object MusicLyricsRomanizer {

    /** One reading per line, null where a line has no reading or is blank. */
    fun readings(
        lines: List<String>,
        style: ReadingStyle,
        hanToPinyin: (String) -> String? = PlatformPinyin::convert,
    ): List<String?> = lines.map { line ->
        if (line.isBlank()) null else reading(line, style, hanToPinyin)
    }

    fun reading(
        text: String,
        style: ReadingStyle,
        hanToPinyin: (String) -> String? = PlatformPinyin::convert,
    ): String? = when (dominantScript(text)) {
        ReadingScript.HANGUL -> romanizeKorean(text).takeIf { it.isNotBlank() }
        ReadingScript.KANA -> {
            if (text.any { isHan(it) }) {
                null
            } else {
                val romaji = kanaToRomaji(text)
                if (style == ReadingStyle.HANGUL) HangulReading.fromRomaji(romaji) else romaji
            }
        }
        ReadingScript.HAN -> {
            val pinyin = hanToPinyin(text)?.takeIf { it.isNotBlank() }
            when {
                pinyin == null -> null
                style == ReadingStyle.HANGUL -> HangulReading.fromPinyin(pinyin)
                else -> pinyin
            }
        }
        else -> null
    }

    /** Kana wins whenever any is present, so Japanese with kanji still counts as Japanese. Otherwise the commonest non-Latin script, if it is at least a tenth of the letters. */
    fun dominantScript(text: String): ReadingScript {
        val counts = EnumMap<ReadingScript, Int>(ReadingScript::class.java)
        var total = 0
        for (ch in text) {
            val script = scriptOf(ch) ?: continue
            counts[script] = (counts[script] ?: 0) + 1
            total++
        }
        if (total == 0) return ReadingScript.UNKNOWN
        if ((counts[ReadingScript.KANA] ?: 0) > 0) return ReadingScript.KANA
        val nonLatin = counts.filterKeys { it != ReadingScript.LATIN }.maxByOrNull { it.value }
            ?: return ReadingScript.LATIN
        return if (nonLatin.value * 10 >= total) nonLatin.key else ReadingScript.UNKNOWN
    }

    private fun scriptOf(ch: Char): ReadingScript? {
        if (!ch.isLetter()) return null
        return when (ch.code) {
            in 0x0041..0x024F -> ReadingScript.LATIN
            in 0x3040..0x30FF -> ReadingScript.KANA
            in 0xAC00..0xD7AF, in 0x1100..0x11FF -> ReadingScript.HANGUL
            in 0x3400..0x4DBF, in 0x4E00..0x9FFF, in 0xF900..0xFAFF -> ReadingScript.HAN
            else -> ReadingScript.OTHER
        }
    }

    private fun isHan(ch: Char): Boolean = scriptOf(ch) == ReadingScript.HAN

    /** A word of kana in romaji (Hepburn-style). Katakana and hiragana both work; other characters pass through. */
    fun kanaToRomaji(text: String): String {
        val katakana = toKatakana(text)
        val romaji = StringBuilder(katakana.length * 2)
        var i = 0
        while (i < katakana.length) {
            val ch = katakana[i]
            when (ch) {
                // a small tsu doubles the sound after it, so happy in kana reads happy with its double p
                'ッ' -> {
                    doubledConsonant(katakana.substring(i + 1))?.let { romaji.append(it) }
                    i++
                }
                // a long-vowel mark stretches the vowel before it
                'ー' -> {
                    romaji.lastOrNull()?.takeIf { it in "aiueo" }?.let { romaji.append(it) }
                    i++
                }
                else -> {
                    val pair = if (i + 1 < katakana.length) KANA_ROMAJI[katakana.substring(i, i + 2)] else null
                    if (pair != null) {
                        romaji.append(pair)
                        i += 2
                    } else {
                        romaji.append(KANA_ROMAJI[ch.toString()] ?: ch.toString())
                        i++
                    }
                }
            }
        }
        return romaji.toString().lowercase()
    }

    private fun toKatakana(text: String): String {
        if (text.none { it in 'ぁ'..'ゖ' }) return text
        return buildString(text.length) {
            for (ch in text) append(if (ch in 'ぁ'..'ゖ') ch + 0x60 else ch)
        }
    }

    private fun doubledConsonant(kana: String): Char? {
        if (kana.isEmpty()) return null
        val sound = (if (kana.length >= 2) KANA_ROMAJI[kana.substring(0, 2)] else null)
            ?: KANA_ROMAJI[kana.substring(0, 1)]
            ?: return null
        return when {
            sound.startsWith("ch") -> 't'
            sound.first() in "aiueon" -> null
            else -> sound.first()
        }
    }

    /**
     * Revised Romanization of a Korean line. A final consonant takes its sound from the next
     * syllable's onset (the table in [KOREAN_FINALS]); when that table has an entry for the pair,
     * the onset is already spoken by it and is not written again.
     */
    fun romanizeKorean(text: String): String {
        val out = StringBuilder(text.length * 2)
        var pendingFinal: Char? = null
        for (ch in text) {
            if (ch in '가'..'힣') {
                val index = ch.code - 0xAC00
                val choIndex = index / (21 * 28)
                val jungIndex = (index % (21 * 28)) / 28
                val jongIndex = index % 28
                val onsetJamo = (0x1100 + choIndex).toChar()
                var onset = KOREAN_ONSETS[choIndex]
                pendingFinal?.let { final ->
                    val pairing = KOREAN_FINALS["$final$onsetJamo"]
                    if (pairing != null) {
                        out.append(pairing)
                        onset = ""
                    } else {
                        out.append(KOREAN_FINALS[final.toString()] ?: final.toString())
                    }
                }
                out.append(onset).append(KOREAN_VOWELS[jungIndex])
                pendingFinal = if (jongIndex == 0) null else (0x11A7 + jongIndex).toChar()
            } else {
                pendingFinal?.let { final ->
                    out.append(KOREAN_FINALS[final.toString()] ?: final.toString())
                    pendingFinal = null
                }
                out.append(ch)
            }
        }
        pendingFinal?.let { final -> out.append(KOREAN_FINALS[final.toString()] ?: final.toString()) }
        return out.toString()
    }

    private val KOREAN_ONSETS = arrayOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h",
    )

    private val KOREAN_VOWELS = arrayOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we",
        "wi", "yu", "eu", "eui", "i",
    )

    // single final consonants, and pairs of final plus the next onset, keyed by their jamo
    private val KOREAN_FINALS: Map<String, String> = mapOf(
        "ᆨ" to "k", "ᆨᄋ" to "g", "ᆨᄂ" to "ngn", "ᆨᄅ" to "ngn", "ᆨᄆ" to "ngm", "ᆨᄒ" to "kh",
        "ᆩ" to "kk", "ᆩᄋ" to "kg", "ᆩᄂ" to "ngn", "ᆩᄅ" to "ngn", "ᆩᄆ" to "ngm", "ᆩᄒ" to "kh",
        "ᆪ" to "k", "ᆪᄋ" to "ks", "ᆪᄂ" to "ngn", "ᆪᄅ" to "ngn", "ᆪᄆ" to "ngm", "ᆪᄒ" to "kch",
        "ᆫ" to "n", "ᆫᄅ" to "ll", "ᆬ" to "n", "ᆬᄋ" to "nj", "ᆬᄂ" to "nn", "ᆬᄅ" to "nn",
        "ᆬᄆ" to "nm", "ᆬᄒ" to "nch", "ᆭ" to "n", "ᆭᄋ" to "nh", "ᆭᄅ" to "nn", "ᆮ" to "t",
        "ᆮᄋ" to "d", "ᆮᄂ" to "nn", "ᆮᄅ" to "nn", "ᆮᄆ" to "nm", "ᆮᄒ" to "th", "ᆯ" to "l",
        "ᆯᄋ" to "r", "ᆯᄂ" to "ll", "ᆯᄅ" to "ll", "ᆰ" to "k", "ᆰᄋ" to "lg", "ᆰᄂ" to "ngn",
        "ᆰᄅ" to "ngn", "ᆰᄆ" to "ngm", "ᆰᄒ" to "lkh", "ᆱ" to "m", "ᆱᄋ" to "lm", "ᆱᄂ" to "mn",
        "ᆱᄅ" to "mn", "ᆱᄆ" to "mm", "ᆱᄒ" to "lmh", "ᆲ" to "p", "ᆲᄋ" to "lb", "ᆲᄂ" to "mn",
        "ᆲᄅ" to "mn", "ᆲᄆ" to "mm", "ᆲᄒ" to "lph", "ᆳ" to "t", "ᆳᄋ" to "ls", "ᆳᄂ" to "nn",
        "ᆳᄅ" to "nn", "ᆳᄆ" to "nm", "ᆳᄒ" to "lsh", "ᆴ" to "t", "ᆴᄋ" to "lt", "ᆴᄂ" to "nn",
        "ᆴᄅ" to "nn", "ᆴᄆ" to "nm", "ᆴᄒ" to "lth", "ᆵ" to "p", "ᆵᄋ" to "lp", "ᆵᄂ" to "mn",
        "ᆵᄅ" to "mn", "ᆵᄆ" to "mm", "ᆵᄒ" to "lph", "ᆶ" to "l", "ᆶᄋ" to "lh", "ᆶᄂ" to "ll",
        "ᆶᄅ" to "ll", "ᆶᄆ" to "lm", "ᆶᄒ" to "lh", "ᆷ" to "m", "ᆷᄅ" to "mn", "ᆸ" to "p",
        "ᆸᄋ" to "b", "ᆸᄂ" to "mn", "ᆸᄅ" to "mn", "ᆸᄆ" to "mm", "ᆸᄒ" to "ph", "ᆹ" to "p",
        "ᆹᄋ" to "ps", "ᆹᄂ" to "mn", "ᆹᄅ" to "mn", "ᆹᄆ" to "mm", "ᆹᄒ" to "psh", "ᆺ" to "t",
        "ᆺᄋ" to "s", "ᆺᄂ" to "nn", "ᆺᄅ" to "nn", "ᆺᄆ" to "nm", "ᆺᄒ" to "sh", "ᆻ" to "t",
        "ᆻᄋ" to "ss", "ᆻᄂ" to "tn", "ᆻᄅ" to "tn", "ᆻᄆ" to "nm", "ᆻᄒ" to "th", "ᆼ" to "ng",
        "ᆽ" to "t", "ᆽᄋ" to "j", "ᆽᄂ" to "nn", "ᆽᄅ" to "nn", "ᆽᄆ" to "nm", "ᆽᄒ" to "ch",
        "ᆾ" to "t", "ᆾᄋ" to "ch", "ᆾᄂ" to "nn", "ᆾᄅ" to "nn", "ᆾᄆ" to "nm", "ᆾᄒ" to "ch",
        "ᆿ" to "k", "ᆿᄋ" to "k", "ᆿᄂ" to "ngn", "ᆿᄅ" to "ngn", "ᆿᄆ" to "ngm", "ᆿᄒ" to "kh",
        "ᇀ" to "t", "ᇀᄋ" to "t", "ᇀᄂ" to "nn", "ᇀᄅ" to "nn", "ᇀᄆ" to "nm", "ᇀᄒ" to "th",
        "ᇁ" to "p", "ᇁᄋ" to "p", "ᇁᄂ" to "mn", "ᇁᄅ" to "mn", "ᇁᄆ" to "mm", "ᇁᄒ" to "ph",
        "ᇂ" to "t", "ᇂᄋ" to "h", "ᇂᄂ" to "nn", "ᇂᄅ" to "nn", "ᇂᄆ" to "mm", "ᇂᄒ" to "t",
        "ᇂᄀ" to "k",
    )

    private val KANA_ROMAJI: Map<String, String> = mapOf(
        "キャ" to "kya", "キュ" to "kyu", "キョ" to "kyo",
        "シャ" to "sha", "シュ" to "shu", "ショ" to "sho",
        "チャ" to "cha", "チュ" to "chu", "チョ" to "cho",
        "ニャ" to "nya", "ニュ" to "nyu", "ニョ" to "nyo",
        "ヒャ" to "hya", "ヒュ" to "hyu", "ヒョ" to "hyo",
        "ミャ" to "mya", "ミュ" to "myu", "ミョ" to "myo",
        "リャ" to "rya", "リュ" to "ryu", "リョ" to "ryo",
        "ギャ" to "gya", "ギュ" to "gyu", "ギョ" to "gyo",
        "ジャ" to "ja", "ジュ" to "ju", "ジョ" to "jo",
        "ヂャ" to "ja", "ヂュ" to "ju", "ヂョ" to "jo",
        "ビャ" to "bya", "ビュ" to "byu", "ビョ" to "byo",
        "ピャ" to "pya", "ピュ" to "pyu", "ピョ" to "pyo",
        "ティ" to "ti", "ディ" to "di", "トゥ" to "tu", "ドゥ" to "du", "テュ" to "tyu", "デュ" to "dyu",
        "ファ" to "fa", "フィ" to "fi", "フェ" to "fe", "フォ" to "fo", "フュ" to "fyu",
        "ウィ" to "wi", "ウェ" to "we", "ウォ" to "wo", "イェ" to "ye",
        "ヴァ" to "va", "ヴィ" to "vi", "ヴェ" to "ve", "ヴォ" to "vo", "ヴュ" to "vyu",
        "シェ" to "she", "ジェ" to "je", "チェ" to "che",
        "ツァ" to "tsa", "ツィ" to "tsi", "ツェ" to "tse", "ツォ" to "tso",
        "クァ" to "kwa", "グァ" to "gwa",
        "ア" to "a", "イ" to "i", "ウ" to "u", "エ" to "e", "オ" to "o",
        "カ" to "ka", "キ" to "ki", "ク" to "ku", "ケ" to "ke", "コ" to "ko",
        "サ" to "sa", "シ" to "shi", "ス" to "su", "セ" to "se", "ソ" to "so",
        "タ" to "ta", "チ" to "chi", "ツ" to "tsu", "テ" to "te", "ト" to "to",
        "ナ" to "na", "ニ" to "ni", "ヌ" to "nu", "ネ" to "ne", "ノ" to "no",
        "ハ" to "ha", "ヒ" to "hi", "フ" to "fu", "ヘ" to "he", "ホ" to "ho",
        "マ" to "ma", "ミ" to "mi", "ム" to "mu", "メ" to "me", "モ" to "mo",
        "ヤ" to "ya", "ユ" to "yu", "ヨ" to "yo",
        "ラ" to "ra", "リ" to "ri", "ル" to "ru", "レ" to "re", "ロ" to "ro",
        "ワ" to "wa", "ヲ" to "o", "ン" to "n",
        "ガ" to "ga", "ギ" to "gi", "グ" to "gu", "ゲ" to "ge", "ゴ" to "go",
        "ザ" to "za", "ジ" to "ji", "ズ" to "zu", "ゼ" to "ze", "ゾ" to "zo",
        "ダ" to "da", "ヂ" to "ji", "ヅ" to "zu", "デ" to "de", "ド" to "do",
        "バ" to "ba", "ビ" to "bi", "ブ" to "bu", "ベ" to "be", "ボ" to "bo",
        "パ" to "pa", "ピ" to "pi", "プ" to "pu", "ペ" to "pe", "ポ" to "po",
        "ヴ" to "vu",
        "ァ" to "a", "ィ" to "i", "ゥ" to "u", "ェ" to "e", "ォ" to "o",
        "ャ" to "ya", "ュ" to "yu", "ョ" to "yo", "ヮ" to "wa",
        "ヰ" to "i", "ヱ" to "e", "ヵ" to "ka", "ヶ" to "ke",
    )
}

/**
 * Hangul readings for romaji and pinyin text, so a Japanese or Chinese word reads with the
 * sound a Korean reader gives it. Adapted from Mochy's HangulReading.
 */
internal object HangulReading {

    private fun syllable(cho: Int, jung: Int, jong: Int = 0): Char =
        (0xAC00 + (cho * 21 + jung) * 28 + jong).toChar()

    private const val G = 0
    private const val N = 2
    private const val D = 3
    private const val R = 5
    private const val M = 6
    private const val B = 7
    private const val S = 9
    private const val SS = 10
    private const val O = 11
    private const val J = 12
    private const val JJ = 13
    private const val CH = 14
    private const val K = 15
    private const val T = 16
    private const val P = 17
    private const val H = 18
    private const val JONG_N = 4
    private const val JONG_S = 19

    private fun vowelIndex(vowel: Char, glide: Char?): Int = when (glide) {
        'y' -> when (vowel) { 'a' -> 2; 'u' -> 17; 'o' -> 12; 'e' -> 7; else -> 20 }
        'w' -> when (vowel) { 'a' -> 9; 'i' -> 16; 'e' -> 15; 'o' -> 14; else -> 13 }
        else -> when (vowel) { 'a' -> 0; 'i' -> 20; 'u' -> 13; 'e' -> 5; else -> 8 }
    }

    private fun addJong(out: StringBuilder, jong: Int): Boolean {
        val last = out.lastOrNull() ?: return false
        if (last !in '가'..'힣' || (last.code - 0xAC00) % 28 != 0) return false
        out.setCharAt(out.lastIndex, last + jong)
        return true
    }

    /** Japanese romaji, as [MusicLyricsRomanizer.kanaToRomaji] writes it, in Hangul. */
    fun fromRomaji(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c !in 'a'..'z') {
                out.append(c)
                i++
                continue
            }
            val next = text.getOrNull(i + 1)
            // a lone n before a consonant or the end of a word is the 응 or ㄴ final
            if (c == 'n' && (next == null || next !in "aiueoy")) {
                if (!addJong(out, JONG_N)) out.append('응')
                i++
                continue
            }
            // a doubled consonant is a small tsu, written as ㅅ under the syllable before
            if (c !in "aiueo" && (c == next || (c == 't' && next == 'c'))) {
                addJong(out, JONG_S)
                i++
                continue
            }
            if (c in "aiueo") {
                out.append(syllable(O, vowelIndex(c, null)))
                i++
                continue
            }
            val onset = ONSETS.firstOrNull { text.startsWith(it, i) }
            if (onset == null) {
                out.append(c)
                i++
                continue
            }
            val vowel = text.getOrNull(i + onset.length)
            // a consonant with no vowel is a small tsu at the end of a word
            if (vowel == null || vowel !in "aiueo") {
                addJong(out, JONG_S)
                i += onset.length
                continue
            }
            var glide: Char? = if (onset.length == 2 && onset[1] in "yw") onset[1] else null
            val cho = when (onset[0]) {
                'k' -> K
                'g' -> G
                'z', 'j' -> J
                'd' -> D
                'n' -> N
                'h' -> H
                'b', 'v' -> B
                'p' -> P
                'm' -> M
                'r' -> R
                'y', 'w' -> O
                's' -> S
                't' -> if (onset == "ts") CH else T
                'c' -> CH
                'f' -> if (vowel == 'u') H else P
                else -> O
            }
            if (onset == "y" || onset == "w") glide = onset[0]
            // sh says shi as 시 and sha as 샤
            if (onset == "sh" && vowel != 'i') glide = 'y'
            val jung = if (vowel == 'u' && glide == null && onset in setOf("s", "z", "ts")) 18
            else vowelIndex(vowel, glide)
            out.append(syllable(cho, jung))
            i += onset.length + 1
        }
        return out.toString()
    }

    private val ONSETS = listOf(
        "ts", "sh", "ch", "ky", "gy", "ny", "hy", "my", "ry", "by", "py", "dy", "ty", "fy", "vy", "kw", "gw",
        "k", "g", "s", "z", "j", "t", "d", "n", "h", "f", "b", "p", "m", "y", "r", "w", "v",
    )

    /** Chinese pinyin in Hangul the way Korean writes Chinese, syllable by syllable: zhong becomes 중. */
    fun fromPinyin(text: String): String =
        PINYIN_SYLLABLE.replace(text.lowercase()) { m -> pinyinSyllable(m.value) ?: m.value }

    private val PINYIN_SYLLABLE = Regex("[a-zü]+")

    private val INITIALS = listOf(
        "zh" to J, "ch" to CH, "sh" to S, "b" to B, "p" to P, "m" to M, "f" to P, "d" to D, "t" to T,
        "n" to N, "l" to R, "g" to G, "k" to K, "h" to H, "j" to J, "q" to CH, "x" to S, "r" to R,
        "z" to JJ, "c" to CH, "s" to SS,
    )

    private val PINYIN_FINALS = mapOf(
        "a" to "아", "o" to "오", "e" to "어", "i" to "이", "u" to "우", "v" to "위", "ü" to "위",
        "ai" to "아이", "ei" to "에이", "ao" to "아오", "ou" to "어우", "an" to "안", "en" to "언",
        "ang" to "앙", "eng" to "엉", "ong" to "웅", "er" to "얼",
        "ia" to "야", "ie" to "예", "iao" to "야오", "iu" to "유", "ian" to "옌", "in" to "인",
        "iang" to "양", "ing" to "잉", "iong" to "융",
        "ua" to "와", "uo" to "워", "uai" to "와이", "ui" to "웨이", "uan" to "완", "un" to "운",
        "uang" to "왕", "ueng" to "웡", "ue" to "웨", "ve" to "웨", "üe" to "웨", "van" to "위안", "vn" to "윈",
    )

    // y and w syllables have no initial of their own
    private val WHOLE = mapOf(
        "ya" to "야", "ye" to "예", "yao" to "야오", "you" to "유", "yan" to "옌", "yin" to "인",
        "yang" to "양", "ying" to "잉", "yong" to "융", "yi" to "이", "yu" to "위", "yue" to "웨",
        "yuan" to "위안", "yun" to "윈", "wu" to "우", "wa" to "와", "wo" to "워", "wai" to "와이",
        "wei" to "웨이", "wan" to "완", "wen" to "원", "wang" to "왕", "weng" to "웡",
    )

    private fun pinyinSyllable(s: String): String? {
        WHOLE[s]?.let { return it }
        val (initial, cho) = INITIALS.firstOrNull { s.startsWith(it.first) } ?: return PINYIN_FINALS[s]
        var final = s.substring(initial.length)
        // j q x take ü, written u in the spelling
        if (initial in setOf("j", "q", "x") && final.startsWith("u")) final = "v" + final.substring(1)
        // the buzzed i of zhi chi shi ri zi ci si is 으
        val body = if (final == "i" && initial in setOf("zh", "ch", "sh", "r", "z", "c", "s")) "으"
        else PINYIN_FINALS[final] ?: return null
        val first = body[0].code - 0xAC00
        var jung = (first % (21 * 28)) / 28
        // after ㅈ ㅉ ㅊ Korean writes the plain vowel: jia 자, jie 제, jiu 주
        if (cho == J || cho == JJ || cho == CH) {
            jung = when (jung) { 2 -> 0; 6 -> 4; 7 -> 5; 12 -> 8; 17 -> 13; else -> jung }
        }
        return syllable(cho, jung, first % 28) + body.substring(1)
    }
}

/**
 * Pinyin for Chinese text, from the platform's own ICU transliterator (Han to Latin), with the
 * tone marks taken off. ü is kept, so lü stays lü for the Hangul reading.
 */
internal object PlatformPinyin {
    private val lock = Any()
    private var transliterator: Transliterator? = null
    private val toneMarks = setOf(0x0300, 0x0301, 0x0304, 0x030C)

    fun convert(text: String): String? = runCatching {
        val raw = synchronized(lock) {
            val instance = transliterator
                ?: Transliterator.getInstance("Han-Latin").also { transliterator = it }
            instance.transliterate(text)
        }
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val withoutTone = decomposed.filter { it.code !in toneMarks }
        Normalizer.normalize(withoutTone, Normalizer.Form.NFC)
    }.getOrNull()
}
