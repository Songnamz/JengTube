package xyz.jeng.jengtube.account

import android.content.Context
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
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
import xyz.jeng.jengtube.appContainer
import xyz.jeng.jengtube.data.settings.SettingsRepository
import xyz.jeng.jengtube.notifications.UploadChecker
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class Profile(val channelId: String?, val name: String, val avatarUrl: String?)

sealed interface AccountState {
    data object SignedOut : AccountState
    data object Working : AccountState
    data class SignedIn(val profile: Profile?) : AccountState
    data class Failed(val message: String) : AccountState
}

class NotSignedInException : Exception("Sign in with Google first (Settings > Account).")

/**
 * Google sign-in for the YouTube Data API. Uses Google Play services' AuthorizationClient: it
 * shows Google's account picker and consent screen once, then hands out short-lived access
 * tokens silently. Needs an Android OAuth client for this app's package and signing key in
 * Google Cloud (see SETUP.md).
 */
class GoogleAccount(private val context: Context, private val settings: SettingsRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<AccountState>(AccountState.SignedOut)
    val state: StateFlow<AccountState> = _state.asStateFlow()

    val api = YoutubeDataApi(this)

    /** Set by MainActivity: launches Google's account/consent screen. */
    var launcher: ((IntentSenderRequest) -> Unit)? = null

    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenAt = 0L

    private val request: AuthorizationRequest
        get() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(YOUTUBE_SCOPE))).build()

    val isSignedIn: Boolean get() = _state.value is AccountState.SignedIn

    /** On app start: if signed in before, get a token silently and load the profile. */
    fun restore() {
        scope.launch {
            if (!settings.isGoogleSignedIn()) return@launch
            _state.value = AccountState.SignedIn(null)
            UploadChecker.schedule(context)
            try {
                accessToken()
                loadProfile()
            } catch (e: NotSignedInException) {
                _state.value = AccountState.SignedOut
                settings.setGoogleSignedIn(false)
            } catch (_: Exception) {
                // Offline etc.: stay signed in, try again on the next request.
            }
        }
    }

    fun signIn() {
        _state.value = AccountState.Working
        scope.launch {
            try {
                val result = Identity.getAuthorizationClient(context).authorize(request).await()
                if (result.hasResolution()) {
                    val pending = result.pendingIntent ?: throw IllegalStateException("No consent screen")
                    val launch = launcher ?: throw IllegalStateException("Open the app to sign in")
                    launch(IntentSenderRequest.Builder(pending.intentSender).build())
                } else {
                    onAuthorized(result)
                }
            } catch (e: Exception) {
                _state.value = AccountState.Failed(describe(e))
            }
        }
    }

    /** Called with the result of Google's consent screen. */
    fun onConsentResult(data: Intent?) {
        scope.launch {
            try {
                val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
                onAuthorized(result)
            } catch (e: Exception) {
                _state.value = if (e is ApiException && e.statusCode == CommonStatusCodes.CANCELED) {
                    AccountState.SignedOut
                } else {
                    AccountState.Failed(describe(e))
                }
            }
        }
    }

    fun signOut() {
        val old = token
        token = null
        _state.value = AccountState.SignedOut
        scope.launch {
            settings.setGoogleSignedIn(false)
            UploadChecker.cancel(context)
            settings.setUploadsChecked(false)
            context.appContainer.uploadNotifications.clear()
            if (old != null) {
                withContext(Dispatchers.IO) { runCatching { GoogleAuthUtil.clearToken(context, old) } }
            }
        }
    }

    fun dismissError() {
        if (_state.value is AccountState.Failed) _state.value = AccountState.SignedOut
    }

    private suspend fun onAuthorized(result: AuthorizationResult) {
        val t = result.accessToken ?: throw IllegalStateException("Google returned no access token")
        tokenLock.withLock {
            token = t
            tokenAt = System.currentTimeMillis()
        }
        settings.setGoogleSignedIn(true)
        _state.value = AccountState.SignedIn(null)
        UploadChecker.schedule(context)
        loadProfile()
    }

    private suspend fun loadProfile() {
        val profile = runCatching { api.myProfile() }.getOrNull()
        if (_state.value is AccountState.SignedIn) _state.value = AccountState.SignedIn(profile)
    }

    /** A valid access token; refreshed silently. Throws [NotSignedInException] if consent is needed. */
    suspend fun accessToken(forceRefresh: Boolean = false): String = tokenLock.withLock {
        val cached = token
        if (!forceRefresh && cached != null && System.currentTimeMillis() - tokenAt < TOKEN_LIFETIME_MS) return cached
        if (forceRefresh && cached != null) {
            withContext(Dispatchers.IO) { runCatching { GoogleAuthUtil.clearToken(context, cached) } }
        }
        val result = Identity.getAuthorizationClient(context).authorize(request).await()
        if (result.hasResolution()) throw NotSignedInException()
        val t = result.accessToken ?: throw NotSignedInException()
        token = t
        tokenAt = System.currentTimeMillis()
        t
    }

    private fun describe(e: Exception): String = when {
        e is ApiException && e.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
            "Google sign-in isn't set up for this app yet. Create the Android OAuth client in Google Cloud (see SETUP.md)."
        e is ApiException && e.statusCode == CommonStatusCodes.NETWORK_ERROR -> "No connection to Google."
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
