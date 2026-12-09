package com.movie.tmdb.app.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.movie.tmdb.app.R
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.data.ConnectivityChecker
import com.movie.tmdb.app.data.ImportReport
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.WatchlistTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

data class TransferState(
    val importing: Boolean = false,
    /** Films matched so far, of how many. */
    val progress: Pair<Int, Int>? = null,
    val report: ImportReport? = null,
    @param:StringRes val error: Int? = null,
    /** How many films the last export wrote; shown once, then cleared. */
    val exported: Int? = null
)

/**
 * Import from IMDb / Letterboxd / Layar CSV files and export Layar's own. Activity-scoped, so the
 * Watchlist and More tabs share one import, and it keeps running while the user switches tabs.
 */
class TransferViewModel(
    private val app: Application,
    private val repository: MovieRepository,
    private val connectivity: ConnectivityChecker
) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(TransferState())
    val state: StateFlow<TransferState> = _state.asStateFlow()

    fun import(uri: Uri) {
        if (_state.value.importing) return
        viewModelScope.launch {
            _state.value = TransferState(importing = true)
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val resolver = app.contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    val bytes = resolver.openInputStream(uri)?.use(::readLimited) ?: error("unreadable")
                    WatchlistTransfer.parse(bytes, name)
                }
                if (parsed.format == null || parsed.rows.isEmpty()) {
                    _state.value = TransferState(error = R.string.import_not_recognised)
                    return@launch
                }
                if (!connectivity.isOnline()) {
                    _state.value = TransferState(error = R.string.error_no_internet)
                    return@launch
                }
                _state.update { it.copy(progress = 0 to parsed.rows.size) }
                val report = repository.importRows(parsed.rows) { done, total ->
                    _state.update { it.copy(progress = done to total) }
                }
                _state.value = TransferState(report = report.copy(skipped = parsed.skipped))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.value = TransferState(error = R.string.import_not_recognised)
            }
        }
    }

    fun export(uri: Uri) {
        viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val csv = repository.exportCsv()
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                        ?: error("unwritable")
                    // Header line plus one line per film.
                    csv.lineSequence().count { it.isNotBlank() } - 1
                }
                _state.value = TransferState(exported = count)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.value = TransferState(error = R.string.export_failed)
            }
        }
    }

    /** Dismisses the report, the error or the export note. */
    fun dismiss() {
        if (!_state.value.importing) _state.value = TransferState()
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            require(out.size() <= WatchlistTransfer.MAX_BYTES) { "File too large" }
        }
        return out.toByteArray()
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as TmdbApplication
                TransferViewModel(app, app.container.repository, app.container.connectivity)
            }
        }
    }
}

/** Opens the system file picker for a list to import; CSV files and Letterboxd's zip. */
@Composable
fun rememberImportLauncher(viewModel: TransferViewModel): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.import(uri)
    }
    return {
        try {
            launcher.launch(IMPORT_MIME_TYPES)
        } catch (_: android.content.ActivityNotFoundException) {
            // No document picker on this device; nothing else would work either.
        }
    }
}

/** Opens the system "save as" screen for the export. */
@Composable
fun rememberExportLauncher(viewModel: TransferViewModel): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) viewModel.export(uri)
    }
    return {
        try {
            launcher.launch("layar-watchlist-${WatchlistTransfer.formatDate(System.currentTimeMillis())}.csv")
        } catch (_: android.content.ActivityNotFoundException) {
        }
    }
}

/** Progress while importing, then what happened. Place once per screen that can import. */
@Composable
fun TransferDialogs(viewModel: TransferViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val report = state.report
    val error = state.error
    val exported = state.exported
    when {
        state.importing -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.import_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val progress = state.progress
                    if (progress == null) {
                        Text(stringResource(R.string.import_reading))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        Text(stringResource(R.string.import_progress, progress.first, progress.second))
                        LinearProgressIndicator(
                            progress = { if (progress.second == 0) 0f else progress.first.toFloat() / progress.second },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {}
        )

        report != null -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.import_done_title)) },
            text = { ImportReportText(report) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.done)) } }
        )

        error != null -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.import_title)) },
            text = { Text(stringResource(error)) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.done)) } }
        )

        exported != null -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.export_title)) },
            text = { Text(pluralStringResource(R.plurals.export_done, exported, exported)) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.done)) } }
        )
    }
}

@Composable
private fun ImportReportText(report: ImportReport) {
    Column(
        modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(pluralStringResource(R.plurals.import_added, report.added, report.added))
        if (report.markedWatched > 0) {
            Text(pluralStringResource(R.plurals.import_marked_watched, report.markedWatched, report.markedWatched))
        }
        if (report.alreadySaved > 0) {
            Text(pluralStringResource(R.plurals.import_already_saved, report.alreadySaved, report.alreadySaved))
        }
        if (report.skipped > 0) {
            Text(pluralStringResource(R.plurals.import_skipped, report.skipped, report.skipped))
        }
        if (report.interrupted) {
            Text(stringResource(R.string.import_interrupted), color = MaterialTheme.colorScheme.error)
        }
        if (report.unmatched.isNotEmpty()) {
            Text(
                pluralStringResource(R.plurals.import_unmatched, report.unmatched.size, report.unmatched.size),
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                report.unmatched.take(MAX_UNMATCHED_SHOWN).joinToString("\n") +
                    if (report.unmatched.size > MAX_UNMATCHED_SHOWN) "\n…" else "",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/** Letterboxd sends a zip; CSVs come labelled every which way depending on the file manager. */
private val IMPORT_MIME_TYPES = arrayOf(
    "text/*",
    "application/csv",
    "application/vnd.ms-excel",
    "application/zip",
    "application/x-zip-compressed",
    "application/octet-stream"
)

private const val MAX_UNMATCHED_SHOWN = 30
