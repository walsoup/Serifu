package app.walsoup.serifu.ml

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection

/**
 * Runs blocking I/O on this connection and disconnects when [block] ends.
 *
 * A socket read ignores coroutine cancellation, so without help a cancelled
 * download or a timed-out request holds its thread until the read timeout. A
 * watcher closes the socket the moment the caller is cancelled; the read then
 * fails and the original cancellation (or timeout) is what the caller sees.
 */
internal suspend fun <T> HttpURLConnection.useCancellable(
    block: suspend (HttpURLConnection) -> T,
): T = coroutineScope {
    val connection = this@useCancellable
    val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            connection.disconnectQuietly()
        }
    }
    try {
        block(connection)
    } catch (t: Throwable) {
        currentCoroutineContext().ensureActive()
        throw t
    } finally {
        connection.disconnectQuietly()
        watcher.cancel()
    }
}

private fun HttpURLConnection.disconnectQuietly() {
    try {
        disconnect()
    } catch (_: Throwable) {
        // Already closed.
    }
}
