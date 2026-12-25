package com.nuvio.tv.livetv.data

/**
 * Decides whether there is memory to read a guide file. The used figure includes garbage that
 * hasn't been collected yet, so a full reading is only believed after a clean-up. Clean-ups are
 * limited per guide file: when they no longer help, the memory really is in use.
 */
internal class GuideMemoryGate(
    private val maxBytes: Long,
    private val usedBytes: () -> Long,
    private val cleanUp: () -> Unit,
    private val report: (String) -> Unit,
) {
    private var cleanUps = 0

    /** Room to begin reading a guide file. */
    fun roomToStart(): Boolean = usedBytes() <= maxBytes * START_SHARE || freed("before reading")

    /** Room to carry on with a guide file that is being read. */
    fun roomToContinue(): Boolean = usedBytes() < maxBytes * STOP_SHARE || freed("while reading")

    private fun freed(stage: String): Boolean {
        if (cleanUps >= MAX_CLEAN_UPS) return false
        cleanUps++
        val before = usedBytes()
        cleanUp()
        val after = usedBytes()
        report("memory clean-up $stage: ${before shr 20} -> ${after shr 20} of ${maxBytes shr 20} MB")
        return after <= maxBytes * START_SHARE
    }

    companion object {
        const val START_SHARE = 0.85
        const val STOP_SHARE = 0.92
        const val MAX_CLEAN_UPS = 4
    }
}
