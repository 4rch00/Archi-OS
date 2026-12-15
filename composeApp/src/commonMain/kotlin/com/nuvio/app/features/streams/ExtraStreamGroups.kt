package com.nuvio.app.features.streams

/**
 * Extra stream groups appended to every stream fetch —[com.nuvio.app.features.player.PlayerStreamsRepository]
 * and [StreamsRepository] alike — registered by a platform feature (the desktop Live TV
 * provider's own copies, so a matched title's standard stream list includes them as
 * "Watch On Demand", the TV app's behaviour). Null when no feature provides any.
 */
object ExtraStreamGroups {
    var provider: (suspend (type: String, videoId: String, season: Int?, episode: Int?) -> List<AddonStreamGroup>)? = null

    /** The Live TV provider's own copies group; details Play settles on it directly. */
    const val ON_DEMAND_ADDON_ID = "nuvio-iptv-on-demand"
}
