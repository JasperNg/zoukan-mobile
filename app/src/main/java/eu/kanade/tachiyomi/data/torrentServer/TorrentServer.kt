package eu.kanade.tachiyomi.data.torrentServer

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import torrServer.TorrServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

/** The native listener is process-wide. Starting it twice terminates the process. */
internal class TorrentServer(
    private val isReady: () -> Boolean = { request("echo") },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    createEngine: () -> Engine = { NativeEngine },
) {
    private val engine by lazy(createEngine)
    private val mutex = Mutex()
    private var started = false

    suspend fun start(path: String, trackers: String) = mutex.withLock {
        withContext(dispatcher) {
            if (!started) {
                // A listener we did not start must also be left alone during shutdown.
                if (isReady()) return@withContext
                engine.start(path)
                started = true
            }
            // Native code stores the list even while the HTTP endpoint is still booting.
            engine.setTrackers(trackers.asTrackerList())
        }
    }

    suspend fun updateTrackers(trackers: String) = mutex.withLock {
        if (started) withContext(dispatcher) { engine.setTrackers(trackers.asTrackerList()) }
    }

    suspend fun awaitReady(timeoutSeconds: Int): Boolean = withContext(dispatcher) {
        withTimeoutOrNull(timeoutSeconds * 1_000L) {
            while (!isReady()) delay(250)
            true
        } ?: false
    }

    suspend fun stop() = mutex.withLock {
        if (!started) return@withLock
        withContext(dispatcher) {
            engine.stop()
            started = false
        }
    }

    private fun String.asTrackerList() = lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString(",\n")

    interface Engine {
        fun start(path: String)
        fun setTrackers(trackers: String)
        fun stop()
    }

    private object NativeEngine : Engine {
        override fun start(path: String) = TorrServer.startTorrentServer(path)

        override fun setTrackers(trackers: String) = TorrServer.addTrackers(trackers)

        override fun stop() {
            TorrServer.stopTorrentServer()
            request("shutdown")
        }
    }
}

// Match the endpoint used by the extension API. Never forward local control requests to a proxy.
private fun request(action: String): Boolean {
    val connection = URL("http://127.0.0.1:8090/$action").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 500
        connection.readTimeout = 500
        connection.responseCode == HttpURLConnection.HTTP_OK && connection.inputStream.use { it.read() != -1 }
    } catch (_: IOException) {
        false
    } finally {
        connection.disconnect()
    }
}
