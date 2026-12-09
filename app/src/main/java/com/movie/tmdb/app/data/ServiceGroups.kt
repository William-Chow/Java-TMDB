package com.movie.tmdb.app.data

import com.movie.tmdb.app.model.Provider

/**
 * JustWatch lists cheaper ad-supported tiers as services of their own ("Netflix Standard with
 * Ads", "Amazon Prime Video with Ads"; seen in the US, 2026-12). Someone who pays for Netflix
 * can watch what the ads tier carries, so the picker shows only "Netflix" and picking it counts
 * the ad tiers too. Channels sold inside another service ("HBO Max Amazon Channel") are real
 * extra subscriptions and stay separate.
 */
object ServiceGroups {

    private const val ADS_SUFFIX = "with ads"

    /** True if [candidate] is an ad-supported tier of [base]: "<base name> … with Ads". */
    fun isAdTierOf(candidate: Provider, base: Provider): Boolean {
        if (candidate.id == base.id) return false
        val name = candidate.name?.trim()?.lowercase() ?: return false
        val baseName = base.name?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        return name.startsWith("$baseName ") && name.endsWith(ADS_SUFFIX)
    }

    /** The services worth offering in the picker: everything except the ad tiers of another. */
    fun pickable(all: List<Provider>): List<Provider> =
        all.filter { candidate -> all.none { base -> isAdTierOf(candidate, base) } }

    /**
     * [picked] (ids from [pickable]) plus the ad tiers of each. Ids that are not in [all] are
     * kept as they are: the country's list may not have loaded, and dropping a choice would be
     * worse than keeping one that no longer matters.
     */
    fun expand(picked: Set<Int>, all: List<Provider>): Set<Int> {
        val byId = all.associateBy { it.id }
        val tiers = picked.mapNotNull(byId::get).flatMap { base -> all.filter { isAdTierOf(it, base) } }
        return picked + tiers.map { it.id }
    }

    /** What to save when the picker closes: the ticked services, minus stale ad tiers, expanded. */
    fun toSave(ticked: Collection<Int>, all: List<Provider>): Set<Int> {
        val pickableIds = pickable(all).mapTo(HashSet()) { it.id }
        val known = all.mapTo(HashSet()) { it.id }
        // An ad tier left over from an earlier save must not survive unticking its base.
        val kept = ticked.filter { it in pickableIds || it !in known }.toSet()
        return expand(kept, all)
    }

    /** The country's services in the order JustWatch ranks them there. */
    fun sortedFor(region: String, all: List<Provider>): List<Provider> =
        all.distinctBy { it.id }.sortedBy { it.priorityIn(region) }
}
