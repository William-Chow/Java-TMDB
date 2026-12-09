package com.movie.tmdb.app

import com.google.gson.Gson
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.ServiceGroups
import com.movie.tmdb.app.model.Provider
import com.movie.tmdb.app.model.ProviderList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceGroupsTest {

    private val netflix = Provider(id = 8, name = "Netflix")
    private val netflixAds = Provider(id = 1796, name = "Netflix Standard with Ads")
    private val netflixKids = Provider(id = 175, name = "Netflix Kids")
    private val prime = Provider(id = 9, name = "Amazon Prime Video")
    private val primeAds = Provider(id = 2100, name = "Amazon Prime Video with Ads")
    private val primeFree = Provider(id = 613, name = "Amazon Prime Video Free with Ads")
    private val hboChannel = Provider(id = 1825, name = "HBO Max Amazon Channel")
    private val all = listOf(netflix, netflixAds, netflixKids, prime, primeAds, primeFree, hboChannel)

    @Test
    fun `ad tiers belong to their service, channels and kids profiles do not`() {
        assertTrue(ServiceGroups.isAdTierOf(netflixAds, netflix))
        assertTrue(ServiceGroups.isAdTierOf(primeAds, prime))
        assertTrue(ServiceGroups.isAdTierOf(primeFree, prime))
        assertFalse(ServiceGroups.isAdTierOf(netflixKids, netflix))
        assertFalse(ServiceGroups.isAdTierOf(hboChannel, prime))
        assertFalse(ServiceGroups.isAdTierOf(netflix, netflix))
    }

    @Test
    fun `the picker hides ad tiers`() {
        assertEquals(listOf(8, 175, 9, 1825), ServiceGroups.pickable(all).map { it.id })
    }

    @Test
    fun `picking a service brings its ad tiers along`() {
        assertEquals(setOf(8, 1796), ServiceGroups.expand(setOf(8), all))
        assertEquals(setOf(9, 2100, 613, 1825), ServiceGroups.expand(setOf(9, 1825), all))
        // An id the country's list doesn't know is kept, not dropped.
        assertEquals(setOf(8, 1796, 999), ServiceGroups.expand(setOf(8, 999), all))
    }

    @Test
    fun `unticking a service drops its ad tier saved earlier`() {
        // Saved before: Netflix + its ad tier + Prime. Now the user unticks Netflix.
        val ticked = setOf(8, 1796, 9) - 8
        assertEquals(setOf(9, 2100, 613), ServiceGroups.toSave(ticked, all))
    }

    @Test
    fun `a country's services follow that country's ranking, not the global one`() {
        // Shape of TMDB's US answer on 2026-12-09: globally Filmtap is 1st and Disney Plus 37th.
        val json = """
            {"results": [
              {"provider_id": 1, "provider_name": "Filmtap", "display_priority": 1, "display_priorities": {"US": 120, "GB": 4}},
              {"provider_id": 337, "provider_name": "Disney Plus", "display_priority": 37, "display_priorities": {"US": 9}},
              {"provider_id": 8, "provider_name": "Netflix", "display_priority": 1, "display_priorities": {"US": 3}},
              {"provider_id": 2, "provider_name": "No regional rank", "display_priority": 50}
            ]}
        """.trimIndent()
        val providers = Gson().fromJson(json, ProviderList::class.java).results!!

        assertEquals(listOf(8, 337, 2, 1), ServiceGroups.sortedFor("US", providers).map { it.id })
        // Where a country has no rank for a service, its global rank stands in.
        assertEquals(listOf(8, 1, 337, 2), ServiceGroups.sortedFor("GB", providers).map { it.id })
    }

    @Test
    fun `the repository orders the picker by the user's country`() = runTest {
        val api = FakeApi().apply {
            regionProviders = listOf(
                Provider(id = 1, name = "Filmtap", displayPriority = 1, displayPriorities = mapOf("MY" to 30)),
                Provider(id = 158, name = "Viu", displayPriority = 21, displayPriorities = mapOf("MY" to 7)),
                Provider(id = 8, name = "Netflix", displayPriority = 1, displayPriorities = mapOf("MY" to 0))
            )
        }
        val repository = MovieRepository(
            api, FakeMovieDao(), FakeWatchlistDao(), FakeSettings(region = "MY"), apiKey = "k", now = { 1L }, language = { "en-US" }
        )

        assertEquals(listOf(8, 158, 1), repository.providersInRegion().map { it.id })
    }
}
