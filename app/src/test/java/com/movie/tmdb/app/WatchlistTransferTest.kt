package com.movie.tmdb.app

import com.movie.tmdb.app.data.Csv
import com.movie.tmdb.app.data.ImportFormat
import com.movie.tmdb.app.data.ImportRow
import com.movie.tmdb.app.data.WatchlistTransfer
import com.movie.tmdb.app.data.toWatchlistEntity
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WatchlistTransferTest {

    @Test
    fun `csv handles quotes, commas, line breaks and CRLF`() {
        val rows = Csv.read("a,\"b, c\",\"say \"\"hi\"\"\"\r\n1,\"two\nlines\",3\r\n")
        assertEquals(listOf(listOf("a", "b, c", "say \"hi\""), listOf("1", "two\nlines", "3")), rows)
        assertEquals("\"b, c\"", Csv.escape("b, c"))
        assertEquals("plain", Csv.escape("plain"))
    }

    @Test
    fun `an IMDb watchlist export keeps films and series, skips episodes, and rated means watched`() {
        val csv = "﻿Position,Const,Created,Modified,Description,Title,Original Title,URL,Title Type,IMDb Rating," +
            "Runtime (mins),Year,Genres,Num Votes,Release Date,Directors,Your Rating,Date Rated\n" +
            "1,tt0111161,2024-01-05,2024-01-05,,The Shawshank Redemption,,https://www.imdb.com/title/tt0111161/,Movie,9.3,142,1994,Drama,3000000,1994-09-23,Frank Darabont,,\n" +
            "2,tt0903747,2024-01-06,2024-01-06,,Breaking Bad,,https://www.imdb.com/title/tt0903747/,TV Series,9.5,49,2008,Drama,2000000,2008-01-20,,,\n" +
            "3,tt1375666,2024-01-07,2024-01-07,,\"Inception\",,https://www.imdb.com/title/tt1375666/,Movie,8.8,148,2010,\"Action, Sci-Fi\",2500000,2010-07-16,Christopher Nolan,9,2024-02-01\n" +
            "4,tt2301451,2024-01-08,2024-01-08,,Ozymandias,,https://www.imdb.com/title/tt2301451/,TV Episode,10,47,2013,Drama,200000,2013-09-15,,,\n"

        val parsed = WatchlistTransfer.parse(csv.toByteArray(), "WATCHLIST.csv")

        assertEquals(ImportFormat.IMDB, parsed.format)
        assertEquals(1, parsed.skipped)
        assertEquals(listOf("tt0111161", "tt0903747", "tt1375666"), parsed.rows.map { it.imdbId })
        assertEquals(listOf(MediaType.MOVIE, MediaType.TV, MediaType.MOVIE), parsed.rows.map { it.type })
        assertEquals(listOf(false, false, true), parsed.rows.map { it.watched })
        // IMDb's 9/10 is four and a half stars.
        assertEquals(listOf(null, null, 9), parsed.rows.map { it.rating })
        assertEquals(WatchlistTransfer.parseDate("2024-01-05"), parsed.rows[0].date)
    }

    @Test
    fun `an IMDb ratings export is all watched`() {
        val csv = "Const,Your Rating,Date Rated,Title,Original Title,URL,Title Type,IMDb Rating,Runtime (mins),Year\n" +
            "tt0133093,10,2023-05-01,The Matrix,,https://www.imdb.com/title/tt0133093/,Movie,8.7,136,1999\n"
        val parsed = WatchlistTransfer.parse(csv.toByteArray(), "ratings.csv")
        assertEquals(listOf(ImportRow(imdbId = "tt0133093", title = "The Matrix", year = 1999, watched = true,
            date = WatchlistTransfer.parseDate("2023-05-01"), type = MediaType.MOVIE, rating = 10)), parsed.rows)
    }

    @Test
    fun `a Letterboxd csv is to-watch or watched by its file name`() {
        val csv = "Date,Name,Year,Letterboxd URI\n2025-03-02,Past Lives,2023,https://boxd.it/abc\n"
        val watchlist = WatchlistTransfer.parse(csv.toByteArray(), "watchlist.csv")
        val watched = WatchlistTransfer.parse(csv.toByteArray(), "watched.csv")

        assertEquals(ImportFormat.LETTERBOXD, watchlist.format)
        assertEquals(ImportRow(title = "Past Lives", year = 2023, watched = false, date = WatchlistTransfer.parseDate("2025-03-02"),
            type = MediaType.MOVIE), watchlist.rows.single())
        assertTrue(watched.rows.single().watched)
    }

    @Test
    fun `a Letterboxd export zip reads watchlist, watched and ratings`() {
        val zip = zipOf(
            "watchlist.csv" to "Date,Name,Year,Letterboxd URI\n2025-01-01,Dune: Part Two,2024,https://boxd.it/1\n",
            "watched.csv" to "Date,Name,Year,Letterboxd URI\n2025-01-02,Aftersun,2022,https://boxd.it/2\n",
            "ratings.csv" to "Date,Name,Year,Letterboxd URI,Rating\n2025-01-02,Aftersun,2022,https://boxd.it/2,4.5\n",
            "profile.csv" to "Date Joined,Username\n2020-01-01,someone\n"
        )

        val parsed = WatchlistTransfer.parse(zip, "letterboxd-someone-2025.zip")
        val merged = WatchlistTransfer.merge(parsed.rows)

        assertEquals(ImportFormat.LETTERBOXD, parsed.format)
        assertEquals(listOf("Dune: Part Two" to false, "Aftersun" to true), merged.map { it.title to it.watched })
        // Letterboxd's 4.5 stars, kept from ratings.csv.
        assertEquals(listOf(null, 9), merged.map { it.rating })
    }

    @Test
    fun `a zip without Letterboxd files is not recognised`() {
        val parsed = WatchlistTransfer.parse(zipOf("notes.txt" to "hello"), "x.zip")
        assertNull(parsed.format)
        assertTrue(parsed.rows.isEmpty())
    }

    @Test
    fun `Layar's export reads back as it was written`() {
        val entries = listOf(
            Movie(id = 438631, title = "Dune", releaseDate = "2021-09-15").toWatchlistEntity(addedAt = 1_700_000_000_000),
            Movie(id = 1, title = "Comma, \"Quoted\"", releaseDate = "1999-01-01")
                .toWatchlistEntity(addedAt = 1_600_000_000_000)
                .copy(watchedAt = 1_650_000_000_000, myRating = 7, note = "Loved the ending,\nreally"),
            Movie(id = 1396, title = "Breaking Bad", releaseDate = "2008-01-20", mediaType = "tv")
                .toWatchlistEntity(addedAt = 1_500_000_000_000)
        )
        val csv = WatchlistTransfer.export(entries)

        assertTrue(csv.startsWith(WatchlistTransfer.LAYAR_HEADER))
        val parsed = WatchlistTransfer.parse(csv.toByteArray(), "layar-watchlist.csv")
        assertEquals(ImportFormat.LAYAR, parsed.format)
        assertEquals(listOf(438631, 1, 1396), parsed.rows.map { it.tmdbId })
        assertEquals(listOf(MediaType.MOVIE, MediaType.MOVIE, MediaType.TV), parsed.rows.map { it.type })
        assertEquals(listOf("Dune", "Comma, \"Quoted\"", "Breaking Bad"), parsed.rows.map { it.title })
        assertEquals(listOf(false, true, false), parsed.rows.map { it.watched })
        assertEquals(listOf(null, 7, null), parsed.rows.map { it.rating })
        assertEquals("Loved the ending,\nreally", parsed.rows[1].note)
        // Dates survive to the day.
        assertEquals(WatchlistTransfer.parseDate(WatchlistTransfer.formatDate(1_650_000_000_000)), parsed.rows[1].date)
    }

    @Test
    fun `a plain title list is read as to watch`() {
        val parsed = WatchlistTransfer.parse("Title,Year\nHeat,1995\n,\nAlien,\n".toByteArray(), "films.csv")
        assertEquals(ImportFormat.GENERIC, parsed.format)
        assertEquals(listOf(ImportRow(title = "Heat", year = 1995), ImportRow(title = "Alien")), parsed.rows)
    }

    @Test
    fun `a file with nothing to go on is not recognised`() {
        assertNull(WatchlistTransfer.parse("foo,bar\n1,2\n".toByteArray(), "x.csv").format)
        assertNull(WatchlistTransfer.parse(ByteArray(0), "x.csv").format)
    }

    @Test
    fun `merging keeps one row per film and watched wins`() {
        val merged = WatchlistTransfer.merge(
            listOf(
                ImportRow(title = "Heat", year = 1995),
                ImportRow(imdbId = "tt1"),
                ImportRow(title = "heat", year = 1995, watched = true),
                ImportRow(imdbId = "tt1", watched = false)
            )
        )
        assertEquals(2, merged.size)
        assertTrue(merged.first { it.title != null }.watched)
        assertFalse(merged.first { it.imdbId != null }.watched)
    }

    @Test
    fun `a film and a series with the same TMDB id stay apart, and a rating survives a watched row`() {
        val merged = WatchlistTransfer.merge(
            listOf(
                ImportRow(tmdbId = 1396, type = MediaType.TV),
                ImportRow(tmdbId = 1396, type = MediaType.MOVIE),
                ImportRow(tmdbId = 7, rating = 8, note = "good"),
                ImportRow(tmdbId = 7, watched = true)
            )
        )
        assertEquals(3, merged.size)
        val seven = merged.single { it.tmdbId == 7 }
        assertTrue(seven.watched)
        assertEquals(8, seven.rating)
        assertEquals("good", seven.note)
    }

    private fun zipOf(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
