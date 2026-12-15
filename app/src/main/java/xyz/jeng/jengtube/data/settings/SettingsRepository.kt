package xyz.jeng.jengtube.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
    /** e.g. "720p"; the closest available resolution not above this is chosen. */
    val defaultQuality: String = "720p",
    val backgroundPlay: Boolean = true,
    val autoPip: Boolean = true,
    /** Play the next "Up next" video when one finishes. */
    val autoplay: Boolean = true,
    /** Skip parts marked on SponsorBlock. */
    val sponsorBlock: Boolean = true,
    /** SponsorBlock categories skipped automatically (others are only marked on the seek bar). */
    val sponsorSkip: Set<String> = xyz.jeng.jengtube.sponsor.SponsorBlock.DEFAULT_SKIP,
    /** Download quality last picked ("720p", or "audio"). */
    val downloadQuality: String = "720p",
    /** Send new Error log entries and crashes to the developer. */
    val sendErrorReports: Boolean = true,
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val quality = stringPreferencesKey("default_quality")
        val background = booleanPreferencesKey("background_play")
        val autoPip = booleanPreferencesKey("auto_pip")
        val autoplay = booleanPreferencesKey("autoplay")
        val sponsorBlock = booleanPreferencesKey("sponsorblock")
        val sponsorSkip = stringSetPreferencesKey("sponsorblock_skip")
        val downloadQuality = stringPreferencesKey("download_quality")
        val sendErrorReports = booleanPreferencesKey("send_error_reports")
        val googleSignedIn = booleanPreferencesKey("google_signed_in")
        val uploadsChecked = booleanPreferencesKey("uploads_checked")
        val googleAccounts = stringPreferencesKey("google_accounts")
        val googleCurrent = stringPreferencesKey("google_current")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setDefaultQuality(value: String) = context.dataStore.edit { it[Keys.quality] = value }
    suspend fun setBackgroundPlay(value: Boolean) = context.dataStore.edit { it[Keys.background] = value }
    suspend fun setAutoPip(value: Boolean) = context.dataStore.edit { it[Keys.autoPip] = value }
    suspend fun setAutoplay(value: Boolean) = context.dataStore.edit { it[Keys.autoplay] = value }
    suspend fun setSponsorBlock(value: Boolean) = context.dataStore.edit { it[Keys.sponsorBlock] = value }
    suspend fun setSponsorSkip(value: Set<String>) = context.dataStore.edit { it[Keys.sponsorSkip] = value }
    suspend fun setDownloadQuality(value: String) = context.dataStore.edit { it[Keys.downloadQuality] = value }
    suspend fun setSendErrorReports(value: Boolean) = context.dataStore.edit { it[Keys.sendErrorReports] = value }

    /** Puts back every setting from a backup (not the Google accounts: you sign in again). */
    suspend fun restore(value: AppSettings) = context.dataStore.edit {
        it[Keys.quality] = value.defaultQuality
        it[Keys.background] = value.backgroundPlay
        it[Keys.autoPip] = value.autoPip
        it[Keys.autoplay] = value.autoplay
        it[Keys.sponsorBlock] = value.sponsorBlock
        it[Keys.sponsorSkip] = value.sponsorSkip
        it[Keys.downloadQuality] = value.downloadQuality
        it[Keys.sendErrorReports] = value.sendErrorReports
    }

    /** Whether the user signed in with Google (the token itself is kept by Google Play services). */
    suspend fun isGoogleSignedIn(): Boolean = context.dataStore.data.first()[Keys.googleSignedIn] ?: false
    suspend fun setGoogleSignedIn(value: Boolean) = context.dataStore.edit { it[Keys.googleSignedIn] = value }

    /** Signed-in Google accounts as JSON ([{email, name, avatar}]), and the active one's email. */
    suspend fun googleAccountsJson(): String? = context.dataStore.data.first()[Keys.googleAccounts]
    suspend fun setGoogleAccountsJson(value: String) = context.dataStore.edit { it[Keys.googleAccounts] = value }
    suspend fun googleCurrent(): String? = context.dataStore.data.first()[Keys.googleCurrent]
    suspend fun setGoogleCurrent(value: String?) = context.dataStore.edit {
        if (value == null) it.remove(Keys.googleCurrent) else it[Keys.googleCurrent] = value
    }

    /**
     * Email of the account in use, "" when signed out. Stays the same when Google only asks to sign in
     * again, so that account's history doesn't disappear meanwhile.
     */
    val activeAccount: Flow<String> = context.dataStore.data.map { it[Keys.googleCurrent].orEmpty() }.distinctUntilChanged()

    /** The account that was added first (older versions kept one history for all accounts), "" if none. */
    suspend fun firstAccount(): String =
        runCatching { org.json.JSONArray(googleAccountsJson() ?: "[]").optJSONObject(0)?.optString("email") }.getOrNull()
            ?.ifEmpty { null } ?: googleCurrent().orEmpty()

    /** The first new-uploads check has run (it records existing videos without notifying). */
    suspend fun uploadsChecked(): Boolean = context.dataStore.data.first()[Keys.uploadsChecked] ?: false
    suspend fun setUploadsChecked(value: Boolean = true) = context.dataStore.edit { it[Keys.uploadsChecked] = value }

    private fun Preferences.toSettings() = AppSettings(
        defaultQuality = this[Keys.quality] ?: "720p",
        backgroundPlay = this[Keys.background] ?: true,
        autoPip = this[Keys.autoPip] ?: true,
        autoplay = this[Keys.autoplay] ?: true,
        sponsorBlock = this[Keys.sponsorBlock] ?: true,
        sponsorSkip = this[Keys.sponsorSkip] ?: xyz.jeng.jengtube.sponsor.SponsorBlock.DEFAULT_SKIP,
        downloadQuality = this[Keys.downloadQuality] ?: "720p",
        sendErrorReports = this[Keys.sendErrorReports] ?: true,
    )

    companion object {
        val QUALITY_OPTIONS = listOf("144p", "240p", "360p", "480p", "720p", "1080p", "1440p", "2160p")
    }
}
