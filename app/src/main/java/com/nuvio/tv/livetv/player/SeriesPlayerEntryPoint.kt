package com.nuvio.tv.livetv.player

import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.repository.SkipIntroRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.domain.repository.SubtitleRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Series-channel playback reaches these from the Live TV player (no extra constructor deps). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SeriesPlayerEntryPoint {
    fun streamRepository(): StreamRepository
    fun directDebridResolver(): DirectDebridResolver
    fun skipIntroRepository(): SkipIntroRepository
    fun playerSettingsDataStore(): PlayerSettingsDataStore
    fun metaRepository(): MetaRepository
    fun subtitleRepository(): SubtitleRepository
    fun profileManager(): ProfileManager
}
