package com.nuvio.app.music

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One import that is matching songs right now. [total] is 0 while the source is still being read.
 */
data class RunningImport(
    val id: String,
    val name: String,
    /** Shown on the source chip, for example "Spotify". */
    val source: String,
    val done: Int = 0,
    val total: Int = 0,
    /** True from the moment Cancel is pressed until the import has actually stopped. */
    val cancelling: Boolean = false
) {
    /** How far matching has got, 0 to 1; 0 while the total is not known yet. */
    val fraction: Float get() = importFraction(done, total)
}

/**
 * Imports that are running now, shared by every import path so the Imported page can show them and
 * cancel them. An import registers itself with [begin], hands over the coroutine job that does the
 * work with [attach], reports with [progress], and always calls [end] when it stops.
 */
object MusicImportTracker {
    private val _running = MutableStateFlow<List<RunningImport>>(emptyList())
    val running: StateFlow<List<RunningImport>> = _running.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()

    fun begin(id: String, name: String, source: String) {
        _running.update { list ->
            list.filterNot { it.id == id } + RunningImport(id = id, name = name, source = source)
        }
    }

    /** Hands over the job that runs import [id], so [cancel] can stop it. */
    fun attach(id: String, job: Job) {
        jobs[id] = job
    }

    /** Updates how far import [id] has got. [name] replaces the shown name when given. */
    fun progress(id: String, done: Int, total: Int, name: String? = null) {
        _running.update { list ->
            list.map { r ->
                if (r.id != id) r else r.copy(
                    name = name ?: r.name,
                    done = done.coerceAtLeast(0),
                    total = total.coerceAtLeast(0)
                )
            }
        }
    }

    /** Removes import [id] from the running list. Safe to call twice. */
    fun end(id: String) {
        jobs.remove(id)
        _running.update { list -> list.filterNot { it.id == id } }
    }

    /**
     * Stops import [id]: cancels its coroutine job, which ends at its next suspension point (at
     * most one search away). The row stays, marked as cancelling, until the import calls [end].
     * Returns false when there is no such import running.
     */
    fun cancel(id: String): Boolean {
        val job = jobs[id] ?: return false
        _running.update { list -> list.map { if (it.id == id) it.copy(cancelling = true) else it } }
        job.cancel(CancellationException("Import cancelled"))
        return true
    }
}

/** Stops every running import: they were filling the library of the account that was in use. */
internal fun MusicImportTracker.cancelAll() {
    running.value.forEach { cancel(it.id) }
}

/** [done] of [total] as a 0 to 1 fraction, clamped, and 0 while [total] is not known. */
internal fun importFraction(done: Int, total: Int): Float =
    if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)

/** What the Imported page says about a finished import. */
internal data class ImportSummary(
    /** Songs the source had that were looked at: matched plus not found. */
    val total: Int,
    val matched: Int,
    val notFound: Int,
    val stopped: Boolean
) {
    val hasMisses: Boolean get() = notFound > 0
}

/**
 * The counts of a stored playlist as a summary, or null for a playlist saved before counts were
 * recorded (the page then falls back to its song count).
 */
internal fun StoredPlaylist.importSummary(): ImportSummary? {
    val matched = matchedCount ?: return null
    val notFound = notFoundCount ?: 0
    if (matched < 0 || notFound < 0) return null
    return ImportSummary(
        total = matched + notFound,
        matched = matched,
        notFound = notFound,
        stopped = importStopped
    )
}

/** The chip text for a playlist: its stored label, or [fallback] for one saved without it. */
internal fun StoredPlaylist.sourceChipLabel(fallback: String): String =
    sourceLabel?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
