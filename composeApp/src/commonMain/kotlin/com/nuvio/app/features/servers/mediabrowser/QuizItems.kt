package com.nuvio.app.features.servers.mediabrowser

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class QuizItems(@SerialName("Items") val items: List<QuizItem> = emptyList())

@Serializable
internal data class QuizItem(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("Type") val type: String = "",
    @SerialName("Album") val album: String? = null,
    @SerialName("AlbumArtist") val albumArtist: String? = null,
    @SerialName("Artists") val artists: List<String> = emptyList(),
    @SerialName("Overview") val overview: String? = null,
    @SerialName("ProductionYear") val year: Int? = null,
    @SerialName("RunTimeTicks") val ticks: Long? = null,
    @SerialName("BackdropImageTags") val backdrops: List<String> = emptyList(),
    @SerialName("People") val people: List<QuizPerson> = emptyList(),
    @SerialName("ProviderIds") val ids: Map<String, String?>? = null,
)

@Serializable
internal data class QuizPerson(
    @SerialName("Id") val id: String? = null,
    @SerialName("Name") val name: String? = null,
    @SerialName("Role") val role: String? = null,
    @SerialName("Type") val type: String? = null,
    @SerialName("PrimaryImageTag") val image: String? = null,
)
