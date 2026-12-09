package com.movie.tmdb.app.data

import com.movie.tmdb.app.model.MediaType
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipInputStream

/**
 * One film or series from an imported list, identified as precisely as the source allows: a TMDB
 * id (Layar's own export), an IMDb id (IMDb exports), or a title and year (Letterboxd).
 */
data class ImportRow(
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val title: String? = null,
    val year: Int? = null,
    val watched: Boolean = false,
    /** When it was added or watched in the source, if it says; epoch millis. */
    val date: Long? = null,
    /** Null when the source doesn't say; matching then tries a film. */
    val type: MediaType? = null,
    /** The user's rating in half stars (1–10), converted from the source's scale. */
    val rating: Int? = null,
    val note: String? = null
) {
    /** What to call it in the "couldn't match" list. */
    val label: String
        get() = listOfNotNull(title?.takeIf { it.isNotBlank() } ?: imdbId ?: tmdbId?.toString(), year?.let { "($it)" })
            .joinToString(" ")
}

enum class ImportFormat { LAYAR, IMDB, LETTERBOXD, GENERIC }

data class ParsedImport(
    val format: ImportFormat?,
    val rows: List<ImportRow>,
    /** Entries Layar can't hold (IMDb lists mix in single episodes, games and podcasts). */
    val skipped: Int = 0
)

/**
 * Reads the lists people already keep elsewhere, so a new user's watchlist isn't empty, and
 * writes Layar's own list back out, so it is never locked in this phone. Pure Kotlin, no I/O.
 */
object WatchlistTransfer {

    const val LAYAR_HEADER = "tmdb_id,type,title,year,status,added,watched,rating,note"
    private const val STATUS_WATCHED = "watched"
    private const val STATUS_TO_WATCH = "to_watch"

    /**
     * [bytes] is a CSV file or a Letterboxd export zip; [fileName] (as the picker reports it)
     * tells a Letterboxd watched.csv from its watchlist.csv when one is picked on its own.
     */
    fun parse(bytes: ByteArray, fileName: String?): ParsedImport =
        if (isZip(bytes)) parseLetterboxdZip(bytes) else parseCsv(decode(bytes), fileName)

    fun parseCsv(text: String, fileName: String?): ParsedImport {
        val table = Csv.read(text).filter { row -> row.any { it.isNotBlank() } }
        if (table.isEmpty()) return ParsedImport(null, emptyList())
        val header = table.first().map { it.trim().lowercase(Locale.ROOT) }
        val body = table.drop(1)
        fun col(vararg names: String) = names.firstNotNullOfOrNull { name -> header.indexOf(name).takeIf { it >= 0 } }
        fun List<String>.at(index: Int?) = index?.let { getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() }

        return when {
            "tmdb_id" in header -> {
                val id = col("tmdb_id"); val type = col("type"); val title = col("title"); val year = col("year")
                val status = col("status"); val added = col("added"); val watched = col("watched")
                val rating = col("rating"); val note = col("note")
                ParsedImport(ImportFormat.LAYAR, body.mapNotNull { row ->
                    val tmdbId = row.at(id)?.toIntOrNull() ?: return@mapNotNull null
                    val isWatched = row.at(status) == STATUS_WATCHED
                    ImportRow(
                        tmdbId = tmdbId,
                        title = row.at(title),
                        year = row.at(year)?.toIntOrNull(),
                        watched = isWatched,
                        date = parseDate(if (isWatched) row.at(watched) else row.at(added)),
                        type = MediaType.from(row.at(type)),
                        rating = row.at(rating)?.toIntOrNull()?.takeIf { it in 1..MAX_RATING },
                        note = row.at(note)
                    )
                })
            }

            "const" in header -> {
                val const = col("const"); val title = col("title"); val year = col("year")
                val type = col("title type"); val rating = col("your rating")
                val created = col("created", "date rated")
                var skipped = 0
                val rows = body.mapNotNull { row ->
                    val imdb = row.at(const)?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
                    val mediaType = imdbType(row.at(type))
                    if (mediaType == null) {
                        skipped++
                        return@mapNotNull null
                    }
                    // IMDb rates out of 10, which is exactly half stars.
                    val stars = row.at(rating)?.toDoubleOrNull()?.let { Math.round(it).toInt() }?.coerceIn(1, MAX_RATING)
                    ImportRow(
                        imdbId = imdb,
                        title = row.at(title),
                        year = row.at(year)?.toIntOrNull(),
                        // A title the user rated is one they have seen.
                        watched = stars != null,
                        date = parseDate(row.at(created)),
                        type = mediaType,
                        rating = stars
                    )
                }
                ParsedImport(ImportFormat.IMDB, rows, skipped)
            }

            "letterboxd uri" in header -> {
                val watched = isLetterboxdWatchedFile(fileName)
                ParsedImport(ImportFormat.LETTERBOXD, letterboxdRows(header, body, watched))
            }

            else -> {
                val title = col("title", "name", "film", "movie") ?: return ParsedImport(null, emptyList())
                val year = col("year", "release year")
                ParsedImport(ImportFormat.GENERIC, body.mapNotNull { row ->
                    val name = row.at(title) ?: return@mapNotNull null
                    ImportRow(title = name, year = row.at(year)?.take(4)?.toIntOrNull())
                })
            }
        }
    }

    /**
     * One row per title. A title in both a watchlist and a watched list counts as watched (on the
     * watched list's date), and a rating or note from any of its rows is kept.
     */
    fun merge(rows: List<ImportRow>): List<ImportRow> {
        val byKey = LinkedHashMap<String, ImportRow>()
        for (row in rows) {
            val key = row.tmdbId?.let { "tmdb:${row.type?.path}:$it" }
                ?: row.imdbId?.let { "imdb:$it" }
                ?: "title:${row.title?.lowercase(Locale.ROOT)}|${row.year}"
            val existing = byKey[key]
            byKey[key] = when {
                existing == null -> row
                row.watched && !existing.watched -> row.copy(
                    rating = row.rating ?: existing.rating,
                    note = row.note ?: existing.note,
                    title = existing.title ?: row.title
                )
                else -> existing.copy(rating = existing.rating ?: row.rating, note = existing.note ?: row.note)
            }
        }
        return byKey.values.toList()
    }

    /** Layar's own CSV: one row per saved title, to watch first. */
    fun export(entries: List<WatchlistEntity>): String = buildString {
        append(LAYAR_HEADER).append("\r\n")
        for (entry in entries) {
            val watched = entry.watchedAt != null
            val fields = listOf(
                entry.id.toString(),
                entry.type.path,
                entry.summary.title ?: entry.summary.originalTitle.orEmpty(),
                entry.summary.releaseDate?.take(4)?.takeIf { it.length == 4 }.orEmpty(),
                if (watched) STATUS_WATCHED else STATUS_TO_WATCH,
                formatDate(entry.addedAt),
                entry.watchedAt?.let(::formatDate).orEmpty(),
                entry.myRating?.toString().orEmpty(),
                entry.note.orEmpty()
            )
            append(fields.joinToString(",") { Csv.escape(it) }).append("\r\n")
        }
    }

    private fun letterboxdRows(header: List<String>, body: List<List<String>>, watched: Boolean): List<ImportRow> {
        val name = header.indexOf("name"); val year = header.indexOf("year"); val date = header.indexOf("date")
        val rating = header.indexOf("rating")
        return body.mapNotNull { row ->
            val title = row.getOrNull(name)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            // Letterboxd rates 0.5–5 stars in halves.
            val stars = row.getOrNull(rating)?.trim()?.toDoubleOrNull()?.let { Math.round(it * 2).toInt() }
                ?.takeIf { it in 1..MAX_RATING }
            ImportRow(
                title = title,
                year = row.getOrNull(year)?.trim()?.toIntOrNull(),
                watched = watched || stars != null,
                date = parseDate(row.getOrNull(date)?.trim()),
                type = MediaType.MOVIE,
                rating = stars
            )
        }
    }

    /**
     * Letterboxd's export zip holds watchlist.csv (to watch), watched.csv (everything logged) and
     * ratings.csv (the stars); diary and reviews only repeat those films, so they are not read.
     */
    private fun parseLetterboxdZip(bytes: ByteArray): ParsedImport {
        val rows = mutableListOf<ImportRow>()
        var found = false
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.substringAfterLast('/').lowercase(Locale.ROOT)
                if (!entry.isDirectory && name in LETTERBOXD_FILES) {
                    val parsed = parseCsv(decode(readLimited(zip)), name)
                    if (parsed.format != null) found = true
                    rows += parsed.rows
                }
            }
        }
        return ParsedImport(if (found) ImportFormat.LETTERBOXD else null, rows)
    }

    /** A list export is a few hundred KB; anything near this is not one (or is a zip bomb). */
    const val MAX_BYTES = 20 * 1024 * 1024

    private fun readLimited(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            require(out.size() <= MAX_BYTES) { "File too large" }
        }
        return out.toByteArray()
    }

    private fun isLetterboxdWatchedFile(fileName: String?): Boolean {
        val name = fileName?.lowercase(Locale.ROOT) ?: return false
        return listOf("watched", "ratings", "diary", "reviews").any { it in name } && "watchlist" !in name
    }

    /**
     * IMDb's "Title Type": series become series; films, TV films, specials and shorts are films;
     * single episodes, games, podcasts and music videos are skipped (null).
     */
    private fun imdbType(type: String?): MediaType? {
        val t = type?.lowercase(Locale.ROOT) ?: return MediaType.MOVIE
        return when {
            listOf("episode", "game", "podcast", "music video").any { it in t } -> null
            "series" in t -> MediaType.TV
            else -> MediaType.MOVIE
        }
    }

    private val LETTERBOXD_FILES = setOf("watchlist.csv", "watched.csv", "ratings.csv")

    /** Half stars: 10 is five stars. */
    const val MAX_RATING = 10

    private fun isZip(bytes: ByteArray) =
        bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()

    /** UTF-8 with or without a byte-order mark (Excel adds one). */
    private fun decode(bytes: ByteArray): String = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")

    private fun dateFormat() = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("UTC")
        isLenient = false
    }

    fun parseDate(value: String?): Long? {
        val text = value?.trim()?.take(10)?.takeIf { it.length == 10 } ?: return null
        return runCatching { dateFormat().parse(text)?.time }.getOrNull()
    }

    fun formatDate(millis: Long): String = dateFormat().format(Date(millis))
}

/** RFC 4180 CSV: quoted fields may hold commas, doubled quotes and line breaks. */
object Csv {

    fun read(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes && c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                !inQuotes && c == ',' -> { row += field.toString(); field.clear() }
                !inQuotes && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row += field.toString(); field.clear()
                    rows += row; row = mutableListOf()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row += field.toString()
            rows += row
        }
        return rows
    }

    fun escape(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else value
}
