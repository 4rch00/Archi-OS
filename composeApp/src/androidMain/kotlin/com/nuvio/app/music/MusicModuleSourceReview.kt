package com.nuvio.app.music

/** Where the sites a listener has looked at and allowed are kept. A plain interface so tests can use memory. */
internal interface MusicSourceReviewStore {
    fun read(moduleId: String): Set<String>?
    fun write(moduleId: String, hosts: Set<String>)
}

/**
 * A source module is only called once the listener has seen the sites it can reach (in the module's details) and
 * tapped Allow. The allowed set is remembered; if an update adds a site that was not in it, the module waits for a
 * new look. Sites the update drops do not matter: fewer is never more access.
 */
internal class MusicSourceReview(private val store: MusicSourceReviewStore) {

    fun isApproved(moduleId: String, hosts: Set<String>): Boolean =
        store.read(moduleId)?.containsAll(hosts) == true

    /** True when the module was allowed before but now reaches a site the listener has not seen. */
    fun hostsChanged(moduleId: String, hosts: Set<String>): Boolean {
        val approved = store.read(moduleId) ?: return false
        return !approved.containsAll(hosts)
    }

    fun approve(moduleId: String, hosts: Set<String>) {
        store.write(moduleId, hosts)
    }
}

/** Keeps allowed sites in memory only. */
internal class MusicMemoryReviewStore : MusicSourceReviewStore {
    private val map = HashMap<String, Set<String>>()

    @Synchronized
    override fun read(moduleId: String): Set<String>? = map[moduleId]

    @Synchronized
    override fun write(moduleId: String, hosts: Set<String>) {
        map[moduleId] = hosts.toSet()
    }
}
