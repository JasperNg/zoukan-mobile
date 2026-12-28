package eu.kanade.tachiyomi.e2e.features

import android.content.Context
import eu.kanade.tachiyomi.network.NetworkHelper
import fi.iki.elonen.NanoHTTPD
import okhttp3.OkHttpClient
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.DataInputStream
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Each test owns a loopback socket and records the requests that actually reached it. */
internal class FeatureHttpServer : NanoHTTPD("127.0.0.1", 0) {
    data class Call(
        val route: String,
        val headers: Map<String, String>,
        val parameters: Map<String, List<String>>,
        val bytes: ByteArray,
    ) {
        val body get() = bytes.decodeToString()
    }

    val url get() = "http://127.0.0.1:$listeningPort"
    val calls = CopyOnWriteArrayList<Call>()
    private val failures = CopyOnWriteArrayList<Throwable>()

    @Volatile
    var respond: (Call) -> Response = { error("Unexpected request to ${it.route}") }

    override fun serve(session: IHTTPSession): Response {
        return try {
            val length = session.headers["content-length"]?.toInt() ?: 0
            require(length in 0..1_048_576)
            val bytes = ByteArray(length)
            DataInputStream(session.inputStream).readFully(bytes)
            val call = Call(
                "${session.method} ${session.uri}",
                session.headers.toMap(),
                session.parameters.toMap(),
                bytes,
            )
            calls.add(call)
            respond(call)
        } catch (failure: Throwable) {
            failures.add(failure)
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Invalid fixture request")
        }
    }

    override fun useGzipWhenAccepted(response: Response) = false

    fun json(body: String) = newFixedLengthResponse(Response.Status.OK, "application/json", body)

    fun assertHealthy() {
        failures.firstOrNull()?.let { throw AssertionError("Loopback request failed", it) }
    }

    /** Preserve each real tracker's auth interceptor and payload, replacing only its origin. */
    fun trackerNetwork(context: Context): NetworkHelper {
        val port = listeningPort
        check(port > 0)
        return object : NetworkHelper(context, Injekt.get()) {
            override val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(10, TimeUnit.SECONDS)
                .dns { host ->
                    check(host == "127.0.0.1")
                    listOf(InetAddress.getByName(host))
                }
                .addInterceptor { chain ->
                    val original = chain.request()
                    val loopback = original.url.newBuilder().scheme("http").host("127.0.0.1").port(port).build()
                    chain.proceed(
                        original.newBuilder().url(loopback).header("X-Tracker-Host", original.url.host).build(),
                    )
                }
                .build()
        }
    }
}
