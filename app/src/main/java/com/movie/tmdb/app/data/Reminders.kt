package com.movie.tmdb.app.data

import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.ReleaseEvent

/** What a release reminder waits for. */
enum class ReminderKind(val tag: String) {
    /** A film opening in cinemas in the user's country. */
    CINEMA("cinema"),

    /** A film coming out to rent or buy there. */
    DIGITAL("digital"),

    /** A series starting a new season. */
    SEASON("season");

    companion object {
        fun fromTag(tag: String?): ReminderKind? = entries.firstOrNull { tag == it.tag || tag?.startsWith(it.tag + ":") == true }
    }
}

/** One dated release: [date] is yyyy-MM-dd; [season] for [ReminderKind.SEASON]. */
data class Release(val kind: ReminderKind, val date: String, val season: Int? = null) {
    /** Stored in `remindKind`: the kind, plus the season number for a season. */
    val tag: String get() = if (season != null) "${kind.tag}:$season" else kind.tag
}

/** A reminder as stored on a watchlist row: a kind, and a date once there is one. */
data class ArmedReminder(val tag: String, val date: String?)

/** A reminder that came due today. */
data class ReminderAlert(val key: String, val type: String, val id: Int, val title: String, val release: Release)

object Reminders {

    /**
     * Dated releases for [title] in [region], soonest first. A film has a cinema date (TMDB
     * types 2 and 3) and a digital one (type 4) per country; where TMDB has nothing for the
     * country, the film's own release date stands in for the cinema date. A series has its next
     * season's premiere, once TMDB has an episode 1 with an air date.
     */
    fun releases(title: Movie, region: String): List<Release> {
        if (title.isTv) {
            val next = title.nextEpisode ?: return emptyList()
            val date = next.airDate.day() ?: return emptyList()
            return if (next.episodeNumber == 1) listOf(Release(ReminderKind.SEASON, date, next.seasonNumber)) else emptyList()
        }
        val events = title.releaseDates?.results?.firstOrNull { it.country == region }?.dates.orEmpty()
        val cinema = events.filter { it.type == TYPE_LIMITED || it.type == TYPE_CINEMA }.firstDay()
            ?: title.releaseDate.day().takeIf { events.isEmpty() }
        val digital = events.filter { it.type == TYPE_DIGITAL }.firstDay()
        return listOfNotNull(
            cinema?.let { Release(ReminderKind.CINEMA, it) },
            digital?.let { Release(ReminderKind.DIGITAL, it) }
        ).sortedBy { it.date }
    }

    /**
     * What a reminder should wait for from [today] (inclusive): the next dated release, or, for a
     * series still being made, its next season even before it has a date. Null when there is
     * nothing left to remind about.
     */
    fun arm(title: Movie, region: String, today: String, inclusive: Boolean = true): ArmedReminder? {
        val next = releases(title, region).firstOrNull { if (inclusive) it.date >= today else it.date > today }
        if (next != null) return ArmedReminder(next.tag, next.date)
        return if (title.isTv && isRunning(title)) ArmedReminder(ReminderKind.SEASON.tag, null) else null
    }

    /** "Returning Series", "In Production", "Planned"…: anything that may still get a new season. */
    fun isRunning(show: Movie): Boolean =
        show.inProduction == true || show.status !in setOf("Ended", "Canceled", "Cancelled")

    /**
     * The release [armed] was waiting for, if it has happened by [today]: from [fresh] data, or,
     * when TMDB no longer lists that kind of release at all (a series whose premiere has aired
     * moves on to episode 2), from the stored date. Seasons match on kind alone, since an undated
     * wait doesn't know the number yet.
     */
    fun due(armed: ArmedReminder, fresh: List<Release>, today: String): Release? {
        val kind = ReminderKind.fromTag(armed.tag) ?: return null
        fresh.firstOrNull { it.kind == kind && it.date <= today }?.let { return it }
        val stored = armed.date ?: return null
        if (stored > today || fresh.any { it.kind == kind }) return null
        return Release(kind, stored, armed.tag.substringAfter(':', "").toIntOrNull())
    }

    private fun List<ReleaseEvent>.firstDay(): String? = mapNotNull { it.date.day() }.minOrNull()

    private fun String?.day(): String? = this?.take(10)?.takeIf { DAY.matches(it) }

    private val DAY = Regex("""\d{4}-\d{2}-\d{2}""")

    private const val TYPE_LIMITED = 2
    private const val TYPE_CINEMA = 3
    private const val TYPE_DIGITAL = 4
}
