package com.nuvio.app.music

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The style sheet of a player: named rules written once and used on many blocks, like a small part of css.
 * [typeRules] are keyed by block type (`"title"`), [classRules] by class name without its dot (`"glow"` for `".glow"`).
 */
internal class SkinStyleSheet(
    val typeRules: Map<String, JsonObject>,
    val classRules: Map<String, JsonObject>,
) {
    val isEmpty: Boolean get() = typeRules.isEmpty() && classRules.isEmpty()

    companion object {
        val NONE = SkinStyleSheet(emptyMap(), emptyMap())
    }
}

/** A player's customise sheet: the module settings it offers, in order, under an optional title. */
internal data class SkinCustomise(val title: String?, val settings: List<String>)

/**
 * A sub-style of a player: the same player with a few things changed. [values] are module settings held at these values
 * while the variant is picked; [player] is the whole player, parsed once when the module loads.
 */
internal data class SkinVariant(
    val id: String,
    val name: String,
    val values: Map<String, String>,
    val player: SkinPlayer,
)

/**
 * Reads a player's style sheet, applies it to its blocks, and reads its customise sheet and variants. Styles resolve
 * the way css does: the block type's rule, then each class in the order written, then the block's own fields. That is
 * done on the JSON before the block is read, so every field a block takes can be styled. Nothing here can run code.
 */
internal object MusicSkinStyles {
    const val MAX_RULES = 40
    const val MAX_VARIANTS = 8
    const val MAX_CUSTOMISE = 12
    private const val MAX_NESTING = 8

    private val typeKey = Regex("[a-z][a-z0-9]{0,30}")
    private val classKey = Regex("[a-z0-9_-]{1,40}")
    private val settingKey = Regex("[A-Za-z0-9_]{1,40}")
    private val variantId = Regex("[A-Za-z0-9_-]{1,40}")

    /** Fields a rule never sets: the block's type, its children and its own class list. */
    private val notStyled = setOf("type", "blocks", "class")

    /** Fields that belong to the variant itself, not to the player it turns into. */
    private val variantOwn = setOf("id", "name", "values", "variants", "substyles")

    /** The style sheet of a player's `styles` object, or [SkinStyleSheet.NONE]. */
    fun sheet(element: JsonElement?): SkinStyleSheet {
        val o = element as? JsonObject ?: return SkinStyleSheet.NONE
        val types = LinkedHashMap<String, JsonObject>()
        val classes = LinkedHashMap<String, JsonObject>()
        var read = 0
        for ((rawKey, value) in o) {
            if (read >= MAX_RULES) break
            val rule = value as? JsonObject ?: continue
            val key = rawKey.trim().lowercase()
            val body = JsonObject(rule.filterKeys { it !in notStyled })
            if (key.startsWith(".")) {
                val name = key.drop(1)
                if (!classKey.matches(name)) continue
                classes[name] = body
            } else {
                val name = key.replace("_", "")
                if (!typeKey.matches(name)) continue
                types[name] = body
            }
            read++
        }
        return if (types.isEmpty() && classes.isEmpty()) SkinStyleSheet.NONE else SkinStyleSheet(types, classes)
    }

    /**
     * The blocks of a `blocks` or `header` array with the style sheet applied to every block, children included. Blocks
     * the sheet does not touch come back as they were.
     */
    fun styled(element: JsonElement?, sheet: SkinStyleSheet, depth: Int = 0): JsonElement? {
        if (sheet.isEmpty || element !is JsonArray || depth > MAX_NESTING) return element
        return JsonArray(element.map { item -> (item as? JsonObject)?.let { styledBlock(it, sheet, depth) } ?: item })
    }

    private fun styledBlock(o: JsonObject, sheet: SkinStyleSheet, depth: Int): JsonObject {
        val merged = LinkedHashMap<String, JsonElement>()
        val type = (o["type"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.replace("_", "")
        if (type != null) sheet.typeRules[type]?.let { merged.putAll(it) }
        val classes = (o["class"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            .split(' ').map { it.trim().lowercase().removePrefix(".") }.filter { it.isNotEmpty() }
        for (name in classes) sheet.classRules[name]?.let { merged.putAll(it) }
        // the block's own fields come last, so they beat the type's rule and every class
        merged.putAll(o)
        val children = o["blocks"]
        if (children is JsonArray) merged["blocks"] = styled(children, sheet, depth + 1) ?: children
        return JsonObject(merged)
    }

    /** The customise sheet of a player: a list of settings, or an object with a title and `settings`. */
    fun customise(element: JsonElement?): SkinCustomise? {
        val title: String?
        val list: JsonArray = when (element) {
            is JsonArray -> {
                title = null
                element
            }
            is JsonObject -> {
                title = (element["title"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                    ?.trim()?.takeIf { it.isNotEmpty() }?.take(60)
                element["settings"] as? JsonArray ?: return null
            }
            else -> return null
        }
        val keys = list.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.contentOrNull?.trim() }
            .filter { settingKey.matches(it) }
            .distinct()
            .take(MAX_CUSTOMISE)
        if (keys.isEmpty()) return null
        return SkinCustomise(title, keys)
    }

    /**
     * The variants of a player. [base] is the player's own object; each variant lays its fields over a copy of it, with
     * `styles` and `keyframes` merged by name, so a variant only brings the parts it changes. [parse] reads the merged
     * object as a whole player.
     */
    fun variants(base: JsonObject, parse: (JsonObject) -> SkinPlayer?): List<SkinVariant> {
        val raw = (base["variants"] ?: base["substyles"]) as? JsonArray ?: return emptyList()
        val shared = JsonObject(base.filterKeys { it != "variants" && it != "substyles" })
        val out = ArrayList<SkinVariant>()
        val seen = HashSet<String>()
        for (item in raw.take(MAX_VARIANTS)) {
            val o = item as? JsonObject ?: continue
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { variantId.matches(it) } ?: continue
            if (!seen.add(id)) continue
            val merged = LinkedHashMap<String, JsonElement>(shared)
            for ((key, value) in o) {
                if (key in variantOwn) continue
                val earlier = merged[key]
                merged[key] = if ((key == "styles" || key == "keyframes") && earlier is JsonObject && value is JsonObject) {
                    JsonObject(earlier + value)
                } else {
                    value
                }
            }
            val player = parse(JsonObject(merged)) ?: continue
            val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.take(40) ?: id
            out += SkinVariant(id = id, name = name, values = heldValues(o), player = player)
        }
        return out
    }

    /** The settings a variant holds while it is picked, from its `values` object. */
    private fun heldValues(o: JsonObject): Map<String, String> {
        val values = o["values"] as? JsonObject ?: return emptyMap()
        return values.entries.asSequence()
            .filter { settingKey.matches(it.key) }
            .mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.take(80)?.let { key to it }
            }
            .take(24)
            .toMap()
    }

    /** The variant with [id] among a player's variants, or null for the player itself. */
    fun pickedVariant(variants: List<SkinVariant>, id: String?): SkinVariant? =
        if (id == null) null else variants.firstOrNull { it.id == id }

    /** The module settings to read while [variant] is picked: the listener's choices with the variant's held values over them. */
    fun heldSettings(settings: Map<String, String>, variant: SkinVariant?): Map<String, String> =
        if (variant == null) settings else settings + variant.values
}
