package com.nuvio.app.youtube

import kotlinx.serialization.Serializable

/** One account or channel profile you can switch to. */
data class YtAccount(
    /** Its place in the engine's list: the engine's own ids are all the same number. */
    val id: Int,
    val name: String,
    val detail: String?,
    val avatar: String?,
    val selected: Boolean
)

data class YouTubeAccountState(
    val signedIn: Boolean = false,
    /** False until the first look at the account has finished, so "Sign in" isn't shown while it's still loading. */
    val checked: Boolean = false,
    /** The account or profile in use. */
    val accountName: String? = null,
    /** Every account and channel profile on this device. */
    val accounts: List<YtAccount> = emptyList(),
    /** The YouTube account this Nuvio One profile is linked to. */
    val linkedAccount: LinkedYouTubeAccount? = null,
    /** The code to enter at [url] while a sign-in is waiting. */
    val code: String? = null,
    val url: String = "youtube.com/activate",
    val error: String? = null
) {
    /** What a phone should open to enter the code; the code is filled in when YouTube allows it. */
    val activateLink: String? get() = code?.let { "https://www.$url?user_code=${it.replace(" ", "-")}" }
}

/** The YouTube account this Nuvio One profile is linked to. */
@Serializable
data class LinkedYouTubeAccount(
    val id: String,
    val name: String,
    val email: String? = null,
    val avatar: String? = null,
)
