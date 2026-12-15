package xyz.jeng.jengtube.account

import xyz.jeng.jengtube.i18n.tr

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.AccountPicker
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.WatchHistory
import xyz.jeng.jengtube.data.settings.SettingsRepository
import xyz.jeng.jengtube.notifications.UploadChecker
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class Profile(val channelId: String?, val name: String, val avatarUrl: String?)

/** A Google account added to JengTube (switchable on the You tab). */
data class SavedAccount(val email: String, val name: String?, val avatarUrl: String?)

sealed interface AccountState {
    data object SignedOut : AccountState
    data object Working : AccountState
    data class SignedIn(val profile: Profile?, val email: String? = null) : AccountState
    data class Failed(val message: String) : AccountState
}

class NotSignedInException : Exception(tr("Sign in with Google first (Settings > Account)."))

/**
 * Google sign-in for the YouTube Data API, with several accounts. Google Play services'
 * AuthorizationClient shows the consent screen once per account, then hands out short-lived
 * access tokens silently. Needs an Android OAuth client for this app's package and signing
 * key in Google Cloud (see SETUP.md).
 */
class GoogleAccount(
    private val context: Context,
    private val settings: SettingsRepository,
    private val watchHistory: WatchHistory,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<AccountState>(AccountState.SignedOut)
    val state: StateFlow<AccountState> = _state.asStateFlow()
    private val _accounts = MutableStateFlow<List<SavedAccount>>(emptyList())
    val accounts: StateFlow<List<SavedAccount>> = _accounts.asStateFlow()

    val api = YoutubeDataApi(this)

    /** Set by MainActivity: Google's consent screen. */
    var launcher: ((IntentSenderRequest) -> Unit)? = null
    /** Set by MainActivity: the system account picker (with "Add account"). */
    var pickerLauncher: ((Intent) -> Unit)? = null

    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenAt = 0L
    /** Active account's email; null for a session from before multi-account support. */
    private var current: String? = null
    /** Account waiting for the consent screen's answer. */
    private var pending: String? = null

    val isSignedIn: Boolean get() = _state.value is AccountState.SignedIn

    /** The signed-in account's own channel (you can't subscribe to yourself). Takes a channel URL or id. */
    fun isMyChannel(channelUrlOrId: String?): Boolean {
        val mine = (_state.value as? AccountState.SignedIn)?.profile?.channelId ?: return false
        val id = channelUrlOrId?.trimEnd('/')?.substringAfterLast('/') ?: return false
        return id == mine
    }
    val currentEmail: String? get() = current

    private fun request(email: String?): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(YOUTUBE_SCOPE)))
            .apply { if (email != null) setAccount(Account(email, "com.google")) }
            .build()

    /** On app start: if signed in before, get a token silently and load the profile. */
    fun restore() {
        scope.launch {
            _accounts.value = loadAccounts()
            if (!settings.isGoogleSignedIn()) return@launch
            current = settings.googleCurrent() ?: _accounts.value.firstOrNull()?.email
            _state.value = AccountState.SignedIn(cachedProfile(current), current)
            UploadChecker.schedule(context)
            try {
                val result = authorizeSilently(current)
                if (current == null) rememberAccount(emailOf(result))
                loadProfile()
            } catch (e: NotSignedInException) {
                _state.value = AccountState.SignedOut
                settings.setGoogleSignedIn(false)
            } catch (_: Exception) {
                // Offline etc.: stay signed in, try again on the next request.
            }
        }
    }

    /** Sign in, or add another account: shows the system account picker. */
    fun signIn() = addAccount()

    fun addAccount() {
        val launch = pickerLauncher
        if (launch == null) {
            _state.value = AccountState.Failed("Open the app to sign in")
            return
        }
        val intent = AccountPicker.newChooseAccountIntent(
            AccountPicker.AccountChooserOptions.Builder()
                .setAllowableAccountsTypes(listOf("com.google"))
                .setAlwaysShowAccountPicker(true)
                .build()
        )
        launch(intent)
    }

    /** Result of the account picker. */
    fun onAccountPicked(data: Intent?) {
        val email = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) ?: return
        authorizeAccount(email)
    }

    fun switchTo(email: String) {
        if (email == current && isSignedIn) return
        authorizeAccount(email)
    }

    private fun authorizeAccount(email: String) {
        val before = _state.value
        _state.value = AccountState.Working
        scope.launch {
            try {
                val result = Identity.getAuthorizationClient(context).authorize(request(email)).await()
                if (result.hasResolution()) {
                    val intent = result.pendingIntent ?: throw IllegalStateException("No consent screen")
                    val launch = launcher ?: throw IllegalStateException("Open the app to sign in")
                    pending = email
                    launch(IntentSenderRequest.Builder(intent.intentSender).build())
                } else {
                    onAuthorized(result, email)
                }
            } catch (e: Exception) {
                _state.value = AccountState.Failed(describe(e))
                if (before is AccountState.SignedIn) scope.launch { restoreAfterFailure(before) }
            }
        }
    }

    /** Called with the result of Google's consent screen. */
    fun onConsentResult(data: Intent?) {
        val email = pending
        pending = null
        scope.launch {
            try {
                val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
                onAuthorized(result, email ?: emailOf(result))
            } catch (e: Exception) {
                _state.value = if (e is ApiException && e.statusCode == CommonStatusCodes.CANCELED) {
                    if (current != null && settings.isGoogleSignedIn()) AccountState.SignedIn(cachedProfile(current), current)
                    else AccountState.SignedOut
                } else {
                    AccountState.Failed(describe(e))
                }
            }
        }
    }

    /** Signs out of the active account; switches to another added account if there is one. */
    fun signOut() {
        val old = token
        val leaving = current
        token = null
        scope.launch {
            if (old != null) withContext(Dispatchers.IO) { runCatching { GoogleAuthUtil.clearToken(context, old) } }
            val rest = _accounts.value.filterNot { it.email == leaving }
            saveAccounts(rest)
            resetPerAccountData()
            val next = rest.firstOrNull()
            if (next != null) {
                current = null
                authorizeAccount(next.email)
            } else {
                current = null
                settings.setGoogleCurrent(null)
                settings.setGoogleSignedIn(false)
                UploadChecker.cancel(context)
                _state.value = AccountState.SignedOut
            }
        }
    }

    fun dismissError() {
        if (_state.value is AccountState.Failed) {
            _state.value = if (current != null && token != null) AccountState.SignedIn(cachedProfile(current), current)
            else AccountState.SignedOut
        }
    }

    private suspend fun restoreAfterFailure(before: AccountState.SignedIn) {
        // A failed switch keeps the previous account usable once the error is dismissed.
        if (before.email != null) current = before.email
    }

    private suspend fun onAuthorized(result: AuthorizationResult, email: String?) {
        val t = result.accessToken ?: throw IllegalStateException("Google returned no access token")
        val switching = email != null && email != current
        tokenLock.withLock {
            token = t
            tokenAt = System.currentTimeMillis()
        }
        if (switching) resetPerAccountData()
        rememberAccount(email)
        settings.setGoogleSignedIn(true)
        _state.value = AccountState.SignedIn(cachedProfile(current), current)
        UploadChecker.schedule(context)
        loadProfile()
    }

    private suspend fun rememberAccount(email: String?) {
        current = email ?: current
        if (_accounts.value.isEmpty()) current?.let { watchHistory.adoptSignedOut(it) }
        settings.setGoogleCurrent(current)
        val e = current ?: return
        if (_accounts.value.none { it.email == e }) saveAccounts(_accounts.value + SavedAccount(e, null, null))
    }

    /** Notifications belong to one account's subscriptions. */
    private suspend fun resetPerAccountData() {
        settings.setUploadsChecked(false)
        context.appContainer.uploadNotifications.clear()
    }

    private suspend fun loadProfile() {
        val profile = runCatching { api.myProfile() }.getOrNull() ?: return
        val e = current
        if (e != null) {
            saveAccounts(_accounts.value.map { if (it.email == e) it.copy(name = profile.name, avatarUrl = profile.avatarUrl) else it })
        }
        if (_state.value is AccountState.SignedIn) _state.value = AccountState.SignedIn(profile, current)
    }

    private fun cachedProfile(email: String?): Profile? =
        _accounts.value.firstOrNull { it.email == email }?.takeIf { it.name != null }?.let { Profile(null, it.name!!, it.avatarUrl) }

    private suspend fun authorizeSilently(email: String?): AuthorizationResult {
        val result = Identity.getAuthorizationClient(context).authorize(request(email)).await()
        if (result.hasResolution()) throw NotSignedInException()
        val t = result.accessToken ?: throw NotSignedInException()
        tokenLock.withLock {
            token = t
            tokenAt = System.currentTimeMillis()
        }
        return result
    }

    /** A valid access token for the active account; refreshed silently. */
    suspend fun accessToken(forceRefresh: Boolean = false): String {
        tokenLock.withLock {
            val cached = token
            if (!forceRefresh && cached != null && System.currentTimeMillis() - tokenAt < TOKEN_LIFETIME_MS) return cached
            if (forceRefresh && cached != null) {
                withContext(Dispatchers.IO) { runCatching { GoogleAuthUtil.clearToken(context, cached) } }
            }
        }
        if (!settings.isGoogleSignedIn()) throw NotSignedInException()
        if (current == null) current = settings.googleCurrent()
        authorizeSilently(current)
        return token ?: throw NotSignedInException()
    }

    @Suppress("DEPRECATION")
    private fun emailOf(result: AuthorizationResult): String? =
        runCatching { result.toGoogleSignInAccount()?.email }.getOrNull()

    private suspend fun loadAccounts(): List<SavedAccount> = runCatching {
        val array = JSONArray(settings.googleAccountsJson() ?: "[]")
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            SavedAccount(o.getString("email"), o.optString("name").ifEmpty { null }, o.optString("avatar").ifEmpty { null })
        }
    }.getOrDefault(emptyList())

    private suspend fun saveAccounts(list: List<SavedAccount>) {
        _accounts.value = list
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("email", it.email).put("name", it.name ?: "").put("avatar", it.avatarUrl ?: "")) }
        settings.setGoogleAccountsJson(array.toString())
    }

    private fun describe(e: Exception): String = when {
        e is ApiException && e.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
            "Google sign-in isn't set up for this app yet. Create the Android OAuth client in Google Cloud (see SETUP.md)."
        e is ApiException && e.statusCode == CommonStatusCodes.NETWORK_ERROR -> tr("No connection to Google.")
        e is ApiException -> "Google sign-in failed (code ${e.statusCode}): ${e.message}"
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        const val YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube"
        private const val TOKEN_LIFETIME_MS = 45 * 60 * 1000L
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
