package xyz.jeng.jengtube.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException

/**
 * Whether the app can use the internet right now. Also false while Android blocks the app's own
 * connection (it does that to apps in the background without a foreground service), not only when
 * the phone has no signal.
 */
class NetworkStatus(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val usable = MutableStateFlow(connectivity.activeNetwork != null)

    val isUsable: Boolean get() = usable.value

    init {
        // Kept for as long as the process lives, like its owner.
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                usable.value = true
            }

            override fun onLost(network: Network) {
                usable.value = false
            }

            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                usable.value = !blocked
            }
        }
        // Without the callback nothing would ever set it back to true: assume it works.
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }.onFailure { usable.value = true }
    }

    /** Waits until the internet can be used. False if it still can't after [timeoutMs]. */
    suspend fun awaitUsable(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { usable.first { it } } != null
}

/** [isConnectionProblem], or the connection broke off while data was coming in. */
internal fun isDroppedConnection(error: Throwable): Boolean =
    isConnectionProblem(error) || generateSequence(error) { it.cause }.take(10).any {
        it is java.net.ProtocolException || it is java.io.EOFException || it is javax.net.ssl.SSLException ||
            it.javaClass.simpleName == "StreamResetException" // OkHttp's, for HTTP/2
    }

/** The connection failed (no internet, DNS, timeout), rather than YouTube refusing or a bug. */
internal fun isConnectionProblem(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(10).any {
        // InterruptedIOException covers timeouts, SocketException covers refused and dropped connections.
        it is UnknownHostException || it is InterruptedIOException || it is SocketException
    }
