package com.nuvio.app.features.games

/** All small games, in the order they are shown. */
internal object PartyKinds {
    val all: List<PartyKind> = listOf(PartyStack.kind, PartyGolf.kind, PartyDice.kind, PartyTown.kind, PartyLies.kind, PartySketch.kind, PartyNight.kind, PartyWord.kind)
    fun of(key: String): PartyKind? = all.firstOrNull { it.key == key }
}
