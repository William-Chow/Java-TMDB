package com.movie.tmdb.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movie.tmdb.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A day as the user's locale writes it ("12 Mar 2027", "2027年3月12日"). */
fun formatDay(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().format(dayFormat())

/** The same for TMDB's yyyy-MM-dd; anything unreadable is shown as it is. */
fun formatIsoDay(day: String): String =
    runCatching { LocalDate.parse(day.take(10)).format(dayFormat()) }.getOrDefault(day)

private fun dayFormat() = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())

/**
 * "How was it?": stars in halves, a short note, and the day it was watched (today by default;
 * people log films days later). Shown after marking something watched, and to edit a rating.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewSheet(
    title: String,
    initialRating: Int?,
    initialNote: String?,
    initialWatchedAt: Long,
    onSave: (rating: Int?, note: String?, watchedAt: Long) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var rating by rememberSaveable { mutableStateOf(initialRating) }
    var note by rememberSaveable { mutableStateOf(initialNote.orEmpty()) }
    var watchedAt by rememberSaveable { mutableLongStateOf(initialWatchedAt) }
    var pickDate by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(stringResource(R.string.review_title), style = MaterialTheme.typography.titleLarge)
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StarPicker(rating = rating, onChange = { rating = it })
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(MAX_NOTE) },
                label = { Text(stringResource(R.string.review_note)) },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )
            AssistChip(
                onClick = { pickDate = true },
                label = { Text(stringResource(R.string.watched_on, formatDay(watchedAt))) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_event), contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.review_skip)) }
                Button(onClick = {
                    onSave(rating, note, watchedAt)
                    onDismiss()
                }) { Text(stringResource(R.string.review_save)) }
            }
        }
    }

    if (pickDate) {
        val zone = ZoneId.systemDefault()
        val todayUtc = LocalDate.now(zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(
            // The picker works in UTC midnights; the stored time is the user's local moment.
            initialSelectedDateMillis = Instant.ofEpochMilli(watchedAt).atZone(zone).toLocalDate()
                .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayUtc
            }
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { picked ->
                        val day = Instant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate()
                        watchedAt = if (day == LocalDate.now(zone)) System.currentTimeMillis()
                        else day.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli()
                    }
                    pickDate = false
                }) { Text(stringResource(R.string.done)) }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text(stringResource(R.string.cancel)) } }
        ) { DatePicker(state = pickerState) }
    }
}

/** Five stars; tapping a full star again makes it a half, so 1–10 half stars are all reachable. */
@Composable
private fun StarPicker(rating: Int?, onChange: (Int?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (star in 1..5) {
            val icon = when {
                rating == null -> R.drawable.ic_star_border
                rating >= star * 2 -> R.drawable.ic_star
                rating == star * 2 - 1 -> R.drawable.ic_star_half
                else -> R.drawable.ic_star_border
            }
            IconButton(onClick = { onChange(if (rating == star * 2) star * 2 - 1 else star * 2) }) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = stringResource(R.string.rate_n_stars, star),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
        if (rating != null) {
            Text(
                text = stringResource(R.string.rating_out_of_five, rating / 2.0),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 8.dp)
            )
            TextButton(onClick = { onChange(null) }) { Text(stringResource(R.string.review_clear)) }
        }
    }
}

private const val MAX_NOTE = 500
