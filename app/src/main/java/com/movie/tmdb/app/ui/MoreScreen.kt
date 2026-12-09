package com.movie.tmdb.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movie.tmdb.app.BuildConfig
import com.movie.tmdb.app.R
import com.movie.tmdb.app.alerts.StreamingCheckWorker
import com.movie.tmdb.app.util.Utils
import java.text.Collator
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreScreen(
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val region by viewModel.settings.region.collectAsStateWithLifecycle()
    val serviceIds by viewModel.settings.serviceIds.collectAsStateWithLifecycle()
    val alertsEnabled by viewModel.settings.alertsEnabled.collectAsStateWithLifecycle()
    val services by viewModel.services.collectAsStateWithLifecycle()
    var showRegion by rememberSaveable { mutableStateOf(false) }
    var showServices by rememberSaveable { mutableStateOf(false) }

    // Re-read on resume: the user may have allowed notifications in system settings meanwhile.
    var canNotify by remember { mutableStateOf(StreamingCheckWorker.canNotify(context)) }
    LifecycleResumeEffect(Unit) {
        canNotify = StreamingCheckWorker.canNotify(context)
        onPauseOrDispose { }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canNotify = granted
        if (!granted) openNotificationSettings(context)
    }

    // Names for the services row; the list itself loads the first time this screen shows.
    LaunchedEffect(region, serviceIds.isNotEmpty()) {
        if (serviceIds.isNotEmpty()) viewModel.loadServices()
    }

    if (showRegion) {
        RegionDialog(
            current = region,
            onPick = {
                viewModel.setRegion(it)
                showRegion = false
            },
            onDismiss = { showRegion = false }
        )
    }
    if (showServices) {
        ServicesDialog(viewModel = viewModel, onDismiss = { showServices = false })
    }

    val transferViewModel: TransferViewModel = viewModel(factory = TransferViewModel.Factory)
    val startImport = rememberImportLauncher(transferViewModel)
    val startExport = rememberExportLauncher(transferViewModel)
    TransferDialogs(transferViewModel)

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_more)) }) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
        ) {
            SectionLabel(stringResource(R.string.section_where_you_watch))
            ListItem(
                headlineContent = { Text(stringResource(R.string.setting_country)) },
                supportingContent = { Text(countryName(region)) },
                trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
                modifier = Modifier.clickable { showRegion = true }
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.setting_services)) },
                supportingContent = {
                    val names = services.providers.filter { it.id in serviceIds }.mapNotNull { it.name }
                    Text(
                        when {
                            serviceIds.isEmpty() -> stringResource(R.string.setting_services_none)
                            names.isEmpty() -> pluralCount(serviceIds.size)
                            else -> names.joinToString(", ")
                        }
                    )
                },
                trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
                modifier = Modifier.clickable { showServices = true }
            )

            HorizontalDivider()
            SectionLabel(stringResource(R.string.section_your_list))
            ListItem(
                headlineContent = { Text(stringResource(R.string.stats_title)) },
                supportingContent = { Text(stringResource(R.string.stats_summary)) },
                modifier = Modifier.clickable(onClick = onOpenStats)
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.import_list)) },
                supportingContent = { Text(stringResource(R.string.import_list_summary)) },
                modifier = Modifier.clickable(onClick = startImport)
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.export_list)) },
                supportingContent = { Text(stringResource(R.string.export_list_summary)) },
                modifier = Modifier.clickable(onClick = startExport)
            )

            HorizontalDivider()
            SectionLabel(stringResource(R.string.section_alerts))
            ListItem(
                headlineContent = { Text(stringResource(R.string.setting_alerts)) },
                supportingContent = {
                    Text(
                        if (alertsEnabled && !canNotify) stringResource(R.string.setting_alerts_blocked)
                        else stringResource(R.string.setting_alerts_summary, countryName(region))
                    )
                },
                trailingContent = {
                    Switch(
                        checked = alertsEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.setAlertsEnabled(enabled)
                            if (enabled && !canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    )
                },
                modifier = Modifier.clickable(enabled = alertsEnabled && !canNotify) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openNotificationSettings(context)
                    }
                }
            )

            HorizontalDivider()
            SectionLabel(stringResource(R.string.section_app))
            ListItem(
                headlineContent = { Text(stringResource(R.string.share_app)) },
                supportingContent = { Text(stringResource(R.string.share_app_summary)) },
                modifier = Modifier.clickable {
                    shareText(context, resources.getString(R.string.share_app_text, Utils.PLAY_STORE_URL))
                }
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.rate_app)) },
                modifier = Modifier.clickable { openUrl(context, Utils.PLAY_STORE_URL) }
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.privacy_policy)) },
                modifier = Modifier.clickable { openUrl(context, resources.getString(R.string.privacy_policy_url)) }
            )

            HorizontalDivider()
            Attribution(modifier = Modifier.padding(16.dp))
        }
    }
}

/** TMDB's terms want their logo and notice in the app's About/credits; JustWatch must be named. */
@Composable
private fun Attribution(modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.about_title, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.titleSmall
        )
        Image(
            painter = painterResource(R.drawable.ic_tmdb_logo),
            contentDescription = stringResource(R.string.tmdb_name),
            modifier = Modifier.width(120.dp)
        )
        Text(text = stringResource(R.string.tmdb_source), style = MaterialTheme.typography.bodySmall)
        Text(text = stringResource(R.string.tmdb_notice), style = MaterialTheme.typography.bodySmall)
        Text(text = stringResource(R.string.justwatch_notice), style = MaterialTheme.typography.bodySmall)
        Text(text = stringResource(R.string.about_independent), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun pluralCount(count: Int): String =
    androidx.compose.ui.res.pluralStringResource(R.plurals.services_count, count, count)

/** Every country Android knows, by its name in the user's language; searchable. */
@Composable
fun RegionDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val countries = remember {
        val collator = Collator.getInstance(Locale.getDefault())
        Locale.getISOCountries().map { it to countryName(it) }.sortedWith { a, b -> collator.compare(a.second, b.second) }
    }
    val shown = remember(query) {
        val q = query.trim()
        if (q.isEmpty()) countries
        else countries.filter { (code, name) -> name.contains(q, ignoreCase = true) || code.equals(q, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.setting_country)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_country)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp).padding(top = 8.dp)) {
                    items(shown, key = { it.first }) { (code, name) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(code) }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(selected = code == current, onClick = { onPick(code) })
                            Text(name, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

/** Tick the services you pay for; the list is TMDB's (from JustWatch) for your country. */
@Composable
fun ServicesDialog(viewModel: SettingsViewModel, onDismiss: () -> Unit) {
    val state by viewModel.services.collectAsStateWithLifecycle()
    val saved by viewModel.settings.serviceIds.collectAsStateWithLifecycle()
    val region by viewModel.settings.region.collectAsStateWithLifecycle()
    var picked by rememberSaveable(saved) { mutableStateOf(saved.toList()) }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(region) { viewModel.loadServices() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.services_dialog_title, countryName(region))) },
        text = {
            val error = state.error
            when {
                state.isLoading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                error != null -> ErrorState(message = stringResource(error), onRetry = viewModel::retryServices)

                state.providers.isEmpty() -> Text(
                    stringResource(R.string.services_none_in_country, countryName(region)),
                    textAlign = TextAlign.Center
                )

                else -> Column {
                    // Picked services first, so a long list never hides what is already chosen.
                    val q = query.trim()
                    val shown = state.providers
                        .filter { q.isEmpty() || it.name.orEmpty().contains(q, ignoreCase = true) }
                        .sortedByDescending { it.id in picked }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.search_services)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 400.dp).padding(top = 8.dp)) {
                        items(shown, key = { it.id }) { provider ->
                            val checked = provider.id in picked
                            val toggle = {
                                picked = if (checked) picked - provider.id else picked + provider.id
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = toggle)
                                    .padding(vertical = 4.dp)
                            ) {
                                ProviderLogo(provider.logoPath, provider.name, size = 36.dp)
                                Text(
                                    text = provider.name.orEmpty(),
                                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                                )
                                Checkbox(checked = checked, onCheckedChange = { toggle() })
                            }
                        }
                    }
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.justwatch_short),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !state.isLoading && state.error == null,
                onClick = {
                    viewModel.setServices(picked)
                    onDismiss()
                }
            ) { Text(stringResource(R.string.done)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_browser_app, Toast.LENGTH_LONG).show()
    }
}

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_browser_app, Toast.LENGTH_LONG).show()
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // Very old or unusual settings app: nothing better to offer.
    }
}
