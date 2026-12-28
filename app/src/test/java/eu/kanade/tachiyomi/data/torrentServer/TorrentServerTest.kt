package eu.kanade.tachiyomi.data.torrentServer

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class TorrentServerTest {
    @Test
    fun `construction and stopping before first use neither probe nor load native code`() = runTest {
        val server = TorrentServer(
            isReady = { error("Unexpected HTTP request") },
            dispatcher = StandardTestDispatcher(testScheduler),
            createEngine = { error("Unexpected native initialization") },
        )
        server.updateTrackers("tracker")
        server.stop()
    }

    @Test
    fun `concurrent requests never double start an unresponsive native listener`() = runTest {
        val engine = RecordingEngine()
        var loads = 0
        val server = TorrentServer({ false }, StandardTestDispatcher(testScheduler)) {
            loads++
            engine
        }
        loads shouldBe 0
        List(8) { launch { server.start("files", " one \n\n two ") } }.joinAll()
        loads shouldBe 1
        engine.starts shouldBe 1
        engine.lastTrackers shouldBe "one,\ntwo"
        server.awaitReady(1) shouldBe false
        server.start("files", "updated")
        engine.starts shouldBe 1
        engine.lastTrackers shouldBe "updated"
        server.stop()
        server.stop()
        engine.stops shouldBe 1
        server.start("files", "new")
        engine.starts shouldBe 2
        loads shouldBe 1
    }

    @Test
    fun `an existing listener is never started or stopped by this process`() = runTest {
        val server = TorrentServer({ true }, StandardTestDispatcher(testScheduler)) {
            error("Already listening")
        }
        server.start("files", "")
        server.awaitReady(1) shouldBe true
        server.stop()
    }

    @Test
    fun `readiness polling suspends until the server answers`() = runTest {
        var ready = false
        val engine = RecordingEngine()
        val server = TorrentServer({ ready }, StandardTestDispatcher(testScheduler)) { engine }
        server.start("files", "")
        launch {
            delay(500)
            ready = true
        }
        server.awaitReady(2) shouldBe true
        engine.starts shouldBe 1
    }

    private class RecordingEngine : TorrentServer.Engine {
        var starts = 0
        var stops = 0
        var lastTrackers = ""

        override fun start(path: String) {
            path shouldBe "files"
            starts++
        }

        override fun setTrackers(trackers: String) {
            lastTrackers = trackers
        }

        override fun stop() {
            stops++
        }
    }
}
