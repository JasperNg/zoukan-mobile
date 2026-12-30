package eu.kanade.tachiyomi.network

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.Closeable
import java.net.InetAddress

/** Native players keep TLS end to end. Share the loopback listener and TCP relay with the WebView proxy. */
internal class DohHttpProxy(
    dns: Dns,
    isAllowedTarget: (InetAddress) -> Boolean = { !it.isOnDevice() },
) : Closeable {
    private val server = TunnelServer(
        dns = { dns },
        okHttpAddress = { null },
        isAllowedTarget = isAllowedTarget,
        maxConnections = 16,
        allowHttp = true,
    )

    val url = "http://${server.address}"

    override fun close() = server.close()
}

internal fun needsMediaProxy(targetUrl: String): Boolean {
    val host = targetUrl.toHttpUrlOrNull()?.host?.trimEnd('.') ?: return false
    if (host == "localhost" || host.endsWith(".localhost") || host == "::1") return false
    // Never resolve a hostname to decide whether to proxy it.
    return !host.startsWith("127.") || host.any { it !in '0'..'9' && it != '.' }
}

internal data class ProxyRequest(val host: String, val port: Int, val forwardHead: String? = null)

/** Use origin form and close after one response so a subsequent request always gets its own DNS decision. */
internal fun forwardHttpRequest(method: String, target: String, version: String, head: String): ProxyRequest? {
    if (!target.startsWith("http://", ignoreCase = true)) return null
    val url = target.toHttpUrlOrNull() ?: return null
    val forwardHead = buildString {
        append(method).append(' ').append(url.encodedPath)
        url.encodedQuery?.let { append('?').append(it) }
        append(" $version\r\nHost: ")
        append(if (':' in url.host) "[${url.host}]" else url.host)
        if (url.port != 80) append(":${url.port}")
        append("\r\n")
        for (line in head.lineSequence().drop(1)) {
            if (line.isEmpty()) break
            when (line.substringBefore(':').trim().lowercase()) {
                "host", "connection", "proxy-connection", "proxy-authorization", "keep-alive" -> continue
                else -> append(line).append("\r\n")
            }
        }
        append("Connection: close\r\n\r\n")
    }
    return ProxyRequest(url.host, url.port, forwardHead)
}
