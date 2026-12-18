package com.nuvio.tv.core.di

import com.nuvio.tv.core.curio.contract.CurioPicksSource
import com.nuvio.tv.core.curio.contract.CurioSettingsSource
import com.nuvio.tv.core.curio.engine.CurioPicksStore
import com.nuvio.tv.core.curio.engine.CurioSettingsStore
import com.nuvio.tv.core.curio.engine.TraktRecommendations
import com.nuvio.tv.core.curio.engine.CurioTraktRecommendations
import dagger.Binds
import dagger.Module
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Binds Curio's data contract to the engine: saved picks and saved settings.
 *
 * The interface was first built against `FakeCurioPicksSource`, which stays in the contract package for
 * tests and previews. Nothing in the interface changed when this binding replaced it.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CurioContractModule {
    @Binds
    @Singleton
    abstract fun curioPicksSource(impl: CurioPicksStore): CurioPicksSource

    @Binds
    @Singleton
    abstract fun curioSettingsSource(impl: CurioSettingsStore): CurioSettingsSource

    @Binds
    @Singleton
    abstract fun traktRecommendations(impl: CurioTraktRecommendations): TraktRecommendations
}

/** Lets composables that have no view model (the settings page) reach the settings source. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface CurioContractEntryPoint {
    fun curioSettingsSource(): CurioSettingsSource

    /** For the hidden titles list in settings: the names of hidden titles, and bringing one back. */
    fun curioPicksSource(): CurioPicksSource
}
