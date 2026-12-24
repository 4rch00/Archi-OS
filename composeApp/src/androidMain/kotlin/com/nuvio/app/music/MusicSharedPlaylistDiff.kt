// what changed on this device since the last sync, as the fewest adds, removes and moves that make the server's copy match
// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

/** One song row on this device, in its current order. */
data class MusicSharedLocalRow(val rowId: Int, val entryId: String?, val remotePos: String?)

sealed interface MusicSharedPlacement {
    data object Start : MusicSharedPlacement
    data class After(val entryId: String) : MusicSharedPlacement
}

data class MusicSharedOp(val kind: Kind, val entryId: String, val rowId: Int?, val placement: MusicSharedPlacement?) {
    enum class Kind(val wire: String) { Add("add"), Remove("remove"), Move("move") }
}

/**
 * Removes first, then one pass in this device's order, so every add or move lands right after the song before it.
 * [snapshot] is what the server held at the last sync.
 */
fun musicSharedDiffOps(
    rows: List<MusicSharedLocalRow>,
    snapshot: MusicSharedSnapshot,
    newEntryId: () -> String,
): List<MusicSharedOp> {
    val ops = mutableListOf<MusicSharedOp>()
    val here = rows.mapNotNullTo(HashSet()) { it.entryId }
    for (gone in snapshot.entries - snapshot.missing - here) {
        ops += MusicSharedOp(MusicSharedOp.Kind.Remove, gone, null, null)
    }

    // the songs the server already has, in this device's order, and their rank on the server
    val known = rows.filter { it.entryId != null && it.remotePos != null && it.entryId in snapshot.entries }
    val serverRank = known.sortedBy { it.remotePos }.withIndex().associate { (rank, row) -> row.entryId!! to rank }
    // the longest run already in the server's order stays put; only the rest moved
    val stay = musicSharedLongestIncreasing(known.map { serverRank.getValue(it.entryId!!) })
        .mapTo(HashSet()) { known[it].entryId!! }

    var previous: String? = null
    for (row in rows) {
        val id = row.entryId
        val at = previous?.let(MusicSharedPlacement::After) ?: MusicSharedPlacement.Start
        previous = when {
            id == null -> newEntryId().also { ops += MusicSharedOp(MusicSharedOp.Kind.Add, it, row.rowId, at) }
            // given an id but never confirmed, say a push that dropped halfway; the server skips one it already has
            id !in snapshot.entries || row.remotePos == null -> id.also {
                ops += MusicSharedOp(MusicSharedOp.Kind.Add, it, row.rowId, at)
            }
            id !in stay -> id.also { ops += MusicSharedOp(MusicSharedOp.Kind.Move, it, row.rowId, at) }
            else -> id
        }
    }
    return ops
}

/** The positions of one longest strictly increasing run in [values]. */
internal fun musicSharedLongestIncreasing(values: List<Int>): List<Int> {
    if (values.isEmpty()) return emptyList()
    val tail = IntArray(values.size)
    val before = IntArray(values.size) { -1 }
    var length = 0
    for (i in values.indices) {
        var lo = 0
        var hi = length
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (values[tail[mid]] < values[i]) lo = mid + 1 else hi = mid
        }
        if (lo > 0) before[i] = tail[lo - 1]
        tail[lo] = i
        if (lo == length) length++
    }
    val run = ArrayList<Int>(length)
    var k = tail[length - 1]
    while (k >= 0) {
        run += k
        k = before[k]
    }
    return run.asReversed()
}
