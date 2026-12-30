package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Job
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import java.io.InputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue

class DohHttpProxyTest {
    private val host = "stream.example.test"
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test
    fun `native proxy is skipped when disabled and for local or loopback media`() {
        mockkStatic(CookieManager::class)
        try {
            every { CookieManager.getInstance() } returns mockk()
            var selected = -1
            val preferences = mockk<NetworkPreferences> { every { dohProvider.get() } answers { selected } }
            val network = NetworkHelper(mockk(), preferences)
            network.isDohEnabled() shouldBe false
            network.proxyUrlFor("https://$host/video") shouldBe null
            selected = PREF_DOH_QUAD9
            network.isDohEnabled() shouldBe true
            listOf(
                "file:///video.mp4",
                "content://local/video",
                "/video.mkv",
                "http://127.0.0.1:8080/a.mp4",
                "http://127.0.0.2/",
                "https://localhost/",
                "https://[::1]/",
                "http://x.localhost./",
            ).forEach { network.proxyUrlFor(it) shouldBe null }
            val player = Job()
            val download = Job()
            try {
                val url = requireNotNull(network.proxyUrlFor("https://$host/video", player))
                network.proxyUrlFor("http://127.example.org/video", download) shouldBe url
                val port = url.toHttpUrl().port
                player.complete()
                Socket(loopback, port).close()
                selected = -1
                network.proxyUrlFor("https://$host/video") shouldBe null
                download.complete()
                shouldThrow<ConnectException> { Socket(loopback, port).close() }
            } finally {
                player.cancel()
                download.cancel()
            }
        } finally {
            unmockkStatic(CookieManager::class)
        }
    }

    @Test
    fun `HTTP forwards the origin path query headers and response bytes via the supplied DNS`() {
        withProxy { site, client ->
            val authority = "$host:${site.localPort}"
            val request = "GET http://$authority/a%20b.ts?k=x%2Fy HTTP/1.1\r\n" +
                "Host: $authority\r\nRange: bytes=0-3\r\nProxy-Connection: keep-alive\r\n\r\n"
            client.getOutputStream().write(request.toByteArray())
            site.accept().use { origin ->
                origin.soTimeout = 5000
                origin.getInputStream().head() shouldBe
                    "GET /a%20b.ts?k=x%2Fy HTTP/1.1\r\nHost: $authority\r\nRange: bytes=0-3\r\nConnection: close\r\n\r\n"
                val response = "HTTP/1.1 206 Partial Content\r\nContent-Length: 4\r\n\r\n".toByteArray() +
                    byteArrayOf(0, 1, -1, 3)
                origin.getOutputStream().write(response)
                client.getInputStream().readNBytes(response.size) shouldBe response
            }
        }
    }

    @Test
    fun `HTTP request bodies survive header parsing and proxy credentials are stripped`() {
        withProxy { site, client ->
            val request = "POST http://$host:${site.localPort}/key HTTP/1.1\r\n" +
                "Proxy-Authorization: Basic x\r\nContent-Length: 3\r\n\r\n"
            val body = byteArrayOf(0, -1, 3)
            client.getOutputStream().write(request.toByteArray() + body)
            site.accept().use { origin ->
                origin.soTimeout = 5000
                val input = origin.getInputStream()
                input.head() shouldBe "POST /key HTTP/1.1\r\nHost: $host:${site.localPort}\r\n" +
                    "Content-Length: 3\r\nConnection: close\r\n\r\n"
                input.readNBytes(body.size) shouldBe body
            }
        }
    }

    @Test
    fun `CONNECT preserves binary payload in both directions including bytes sent with the request`() {
        withProxy { site, client ->
            val request = "CONNECT $host:${site.localPort} HTTP/1.1\r\nHost: $host\r\n\r\n"
            val payload = ByteArray(32769) { it.toByte() }
            client.getOutputStream().write(request.toByteArray() + payload)
            client.getInputStream().head() shouldBe "HTTP/1.1 200 Connection Established\r\n\r\n"
            site.accept().use { origin ->
                origin.soTimeout = 5000
                val bytes = origin.getInputStream().readNBytes(payload.size)
                bytes shouldBe payload
                origin.getOutputStream().write(bytes)
                client.getInputStream().readNBytes(payload.size) shouldBe payload
            }
        }
    }

    private fun withProxy(block: (ServerSocket, Socket) -> Unit) {
        val lookups = ConcurrentLinkedQueue<String>()
        val dns = Dns {
            lookups += it
            listOf(loopback)
        }
        ServerSocket(0, 1, loopback).use { site ->
            site.soTimeout = 5000
            DohHttpProxy(dns, isAllowedTarget = { it == loopback }).use { proxy ->
                val url = proxy.url.toHttpUrl()
                url.host shouldBe "127.0.0.1"
                Socket(loopback, url.port).use { client ->
                    client.soTimeout = 5000
                    block(site, client)
                }
            }
        }
        lookups.toList() shouldBe listOf(host)
    }

    private fun InputStream.head(): String = buildString {
        while (!endsWith("\r\n\r\n")) {
            val byte = read()
            check(byte >= 0)
            append(byte.toChar())
        }
    }
}
