package com.movie.tmdb.app.data

import android.content.Context
import android.content.SharedPreferences
import android.telephony.TelephonyManager
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** What the user chose: their country, the streaming services they pay for, and alerts. */
interface SettingsStore {
    /** ISO 3166-1 alpha-2, upper case: where-to-watch data and cinema dates are per country. */
    val region: StateFlow<String>
    val serviceIds: StateFlow<Set<Int>>
    val alertsEnabled: StateFlow<Boolean>

    fun setRegion(region: String)
    fun setServiceIds(ids: Set<Int>)
    fun setAlertsEnabled(enabled: Boolean)

    /** Android 13+ asks once for the notification permission; we only ask on the first save. */
    var notificationPermissionAsked: Boolean

    /** Google Play's in-app review sheet is offered once, after the user has watched a few films. */
    var reviewAsked: Boolean
}

class UserSettings(context: Context) : SettingsStore {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _region = MutableStateFlow(
        prefs.getString(KEY_REGION, null) ?: detectRegion(context)
    )
    override val region: StateFlow<String> = _region.asStateFlow()

    private val _serviceIds = MutableStateFlow(
        prefs.getStringSet(KEY_SERVICES, emptySet()).orEmpty().mapNotNull(String::toIntOrNull).toSet()
    )
    override val serviceIds: StateFlow<Set<Int>> = _serviceIds.asStateFlow()

    private val _alertsEnabled = MutableStateFlow(prefs.getBoolean(KEY_ALERTS, true))
    override val alertsEnabled: StateFlow<Boolean> = _alertsEnabled.asStateFlow()

    override fun setRegion(region: String) {
        val normalized = region.uppercase(Locale.ROOT)
        if (normalized == _region.value) return
        prefs.edit {
            putString(KEY_REGION, normalized)
            // Services differ per country; ids picked for the old one would silently filter
            // the new one's list down to nothing.
            remove(KEY_SERVICES)
        }
        _serviceIds.value = emptySet()
        _region.value = normalized
    }

    override fun setServiceIds(ids: Set<Int>) {
        prefs.edit { putStringSet(KEY_SERVICES, ids.map(Int::toString).toSet()) }
        _serviceIds.value = ids
    }

    override fun setAlertsEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ALERTS, enabled) }
        _alertsEnabled.value = enabled
    }

    override var notificationPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_PERMISSION_ASKED, value) }

    override var reviewAsked: Boolean
        get() = prefs.getBoolean(KEY_REVIEW_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_REVIEW_ASKED, value) }

    private companion object {
        const val KEY_REGION = "region"
        const val KEY_SERVICES = "service_ids"
        const val KEY_ALERTS = "alerts_enabled"
        const val KEY_PERMISSION_ASKED = "notification_permission_asked"
        const val KEY_REVIEW_ASKED = "review_asked"

        /** The SIM or network country is where the user actually is; the locale is a guess. */
        fun detectRegion(context: Context): String {
            val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            val candidates = listOf(
                runCatching { telephony?.simCountryIso }.getOrNull(),
                runCatching { telephony?.networkCountryIso }.getOrNull(),
                Locale.getDefault().country
            )
            return candidates
                .firstOrNull { it != null && it.length == 2 }
                ?.uppercase(Locale.ROOT)
                ?: "US"
        }
    }
}

/** TMDB wants "es-AR" or "pt-BR"; Android may hand over legacy codes or numeric regions. */
object TmdbLanguage {
    fun current(locale: Locale = Locale.getDefault()): String = of(locale)

    fun of(locale: Locale): String {
        val language = when (val code = locale.language.lowercase(Locale.ROOT)) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            "" -> "en"
            else -> code
        }
        val country = locale.country
        return if (country.length == 2) "$language-${country.uppercase(Locale.ROOT)}" else language
    }

    /** Untagged and English trailers are shown too: many films only have those. */
    fun videoLanguages(language: String): String {
        val base = language.substringBefore('-')
        return if (base == "en") "en,null" else "$base,en,null"
    }
}
