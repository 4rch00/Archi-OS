package com.nuvio.app.livetv.sports

/** Your clubs' own buttons on the Sports page. Which ones is up to each profile, like everything you follow. */
internal object SportsClubs {
    /** As many as fit into the bar; the others are under My Sports. */
    const val SHOWN = 4
    private const val PREFIX = "club_"

    fun pick(team: FollowedTeam): String = PREFIX + team.key

    /** The club a pick stands for, while this profile still follows it. */
    fun of(pick: String?, follows: SportsFollows): FollowedTeam? =
        if (pick == null || !pick.startsWith(PREFIX)) null else follows.teams.firstOrNull { pick(it) == pick }

    /** A club keeps its id in the league, in Europe and in the cups. */
    fun plays(team: FollowedTeam, ev: SportsEvent): Boolean =
        ev.sides.any { it.team.id == team.teamId } &&
            (ev.leagueId == team.leagueId || SportsCatalog.teamFamily(ev.leagueId) == SportsCatalog.teamFamily(team.leagueId))
}
