package com.nuvio.app.features.streams

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout

/**
 * Keeps one slow or broken source from holding up all the others: every source has a time of its
 * own, a short hiccup is tried again once, and one that failed several times in a row gets only a
 * short chance for a while. Nothing is ever switched off; the first good answer clears its record.
 */
internal object SourceGuard {
    private const val STRIKES = 3
    private const val WARY_FOR_MS = 3 * 60_000L
    private const val HICCUP_MS = 4_000L

    private class Record(val strikes: Int, val at: Long)

    private val records = MutableStateFlow<Map<String, Record>>(emptyMap())

    /** How long [source] may take now. */
    fun limit(source: String, usual: Long, wary: Long): Long {
        val record = records.value[source] ?: return usual
        return if (record.strikes >= STRIKES && epochMs() - record.at < WARY_FOR_MS) wary else usual
    }

    fun answered(source: String) = records.update { it - source }

    fun failed(source: String) = records.update { it + (source to Record((it[source]?.strikes ?: 0) + 1, epochMs())) }

    suspend fun <T> run(source: String, usual: Long = 30_000L, wary: Long = 12_000L, block: suspend () -> T): T {
        val limit = limit(source, usual, wary)
        val started = epochMs()
        return try {
            withTimeout(limit) {
                try {
                    block()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: IllegalStateException) {
                    // It did answer, with a refusal: asking again changes nothing.
                    throw error
                } catch (error: Exception) {
                    if (epochMs() - started > HICCUP_MS) throw error
                    delay(400)
                    block()
                }
            }.also { answered(source) }
        } catch (error: TimeoutCancellationException) {
            failed(source)
            throw SourceTooSlowException(limit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failed(source)
            throw error
        }
    }
}

internal class SourceTooSlowException(limitMs: Long) : Exception("No answer within ${limitMs / 1000} seconds")
