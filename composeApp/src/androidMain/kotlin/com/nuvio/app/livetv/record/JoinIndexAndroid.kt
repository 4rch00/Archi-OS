package com.nuvio.app.livetv.record

import java.io.File

/**
 * `File` overloads of the shared (commonMain) recording index helpers. Android sources and the
 * existing recording tests keep working with paths to folders; the shared implementation takes
 * absolute path strings and goes through `RecordingPlatform`.
 */

internal fun JoinIndex.Companion.exists(dir: File): Boolean = exists(dir.absolutePath)

internal fun JoinIndex.Companion.finished(dir: File): Boolean = finished(dir.absolutePath)

internal fun JoinIndex.Companion.start(dir: File) = start(dir.absolutePath)

internal fun JoinIndex.Companion.read(dir: File): JoinIndex? = read(dir.absolutePath)

internal fun JoinIndex.Companion.write(
    dir: File,
    mode: JoinIndex.Mode?,
    base: String?,
    files: List<JoinIndex.JoinFile>,
    pieces: Collection<JoinIndex.JoinPiece>
) = write(dir.absolutePath, mode, base, files, pieces)

internal fun JoinIndex.Companion.addPiece(dir: File, p: JoinIndex.JoinPiece) = addPiece(dir.absolutePath, p)

internal fun JoinIndex.Companion.decide(dir: File, rec: LiveTvRecording): JoinIndex? = decide(dir.absolutePath, rec)

internal fun JoinIndex.Companion.join(dir: File, start: JoinIndex): JoinIndex = join(dir.absolutePath, start)

internal fun JoinIndex.Companion.finish(
    dir: File,
    rec: LiveTvRecording,
    idx: JoinIndex? = read(dir.absolutePath)
): JoinIndex? = finish(dir.absolutePath, rec, idx)

internal fun JoinIndex.Companion.rewritePlaylist(dir: File, durationSec: Double): Boolean =
    rewritePlaylist(dir.absolutePath, durationSec)

internal fun JoinIndex.Companion.playlistOrder(dir: File): List<String> = playlistOrder(dir.absolutePath)

internal fun RecordingPieces.find(dir: File, name: String): RecordingPieces.Part? = find(dir.absolutePath, name)
