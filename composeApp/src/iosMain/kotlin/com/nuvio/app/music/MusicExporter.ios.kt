package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song

/**
 * Exporting downloads to shared storage is Android-only for now: direct exports report failure,
 * and background exports are a no-op with no progress or finish callbacks.
 */
internal actual object MusicExporter {
    actual fun exportInBackground(
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit,
        onFinished: (MusicExportResult) -> Unit,
    ) {
        // No shared-storage exporter on iOS yet.
    }

    actual suspend fun export(
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit,
    ): MusicExportResult = MusicExportResult.Failed
}
