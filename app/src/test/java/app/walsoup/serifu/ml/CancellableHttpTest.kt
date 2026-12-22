package app.walsoup.serifu.ml

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CancellableHttpTest {
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))

    @After
    fun stop() = server.close()

    @Test
    fun cancellingInterruptsAReadThatNeverAnswers() = runBlocking {
        val accepted = CountDownLatch(1)
        acceptAndStaySilent(accepted)
        val job = CoroutineScope(Dispatchers.IO + Job()).launch {
            open().useCancellable { it.responseCode }
        }
        assertTrue(accepted.await(5, TimeUnit.SECONDS))
        // The read timeout is 60 s: returning sooner proves the socket was closed.
        withTimeout(5_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
    }

    @Test
    fun aTimeoutIsReportedAsATimeoutNotAsASocketError() = runBlocking {
        acceptAndStaySilent(CountDownLatch(1))
        val started = System.nanoTime()
        try {
            withContext(Dispatchers.IO) {
                withTimeout(300) { open().useCancellable { it.responseCode } }
            }
            fail("expected a timeout")
        } catch (_: TimeoutCancellationException) {
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 10)
        }
    }

    @Test
    fun aRealIoErrorIsPassedOn() = runBlocking {
        try {
            open().useCancellable<Unit> { throw IOException("boom") }
            fail("expected the I/O error")
        } catch (expected: IOException) {
            assertEquals("boom", expected.message)
        }
    }

    private fun open() = (URL("http://127.0.0.1:${server.localPort}/").openConnection() as HttpURLConnection).apply {
        connectTimeout = 5_000
        readTimeout = 60_000
    }

    private fun acceptAndStaySilent(accepted: CountDownLatch) {
        thread(isDaemon = true) {
            try {
                val socket = server.accept()
                socket.getInputStream().read()
                accepted.countDown()
                socket.getInputStream().readBytes()
            } catch (_: IOException) {
                // The client or the test closed the socket.
            }
        }
    }
}
