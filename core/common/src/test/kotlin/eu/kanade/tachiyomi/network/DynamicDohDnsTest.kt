package eu.kanade.tachiyomi.network

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

class DynamicDohDnsTest {
    private var selected = -1
    private val preferences = mockk<NetworkPreferences> {
        every { dohProvider.get() } answers { selected }
    }
    private val systemAnswer = listOf(InetAddress.getByName("127.0.0.1"))
    private val system = Dns { systemAnswer }

    @Test
    fun `existing clients follow the current setting and reuse each provider`() {
        val created = mutableListOf<Int>()
        val dns = DynamicDohDns(preferences, system) { id ->
            created += id
            Dns { listOf(InetAddress.getByName("192.0.2.$id")) }
        }
        val client = OkHttpClient.Builder().dns(dns).build()
        val derived = client.newBuilder().build()
        fun resolve() = derived.dns.lookup("cdn.example.org").single().hostAddress

        resolve() shouldBe "127.0.0.1"
        selected = PREF_DOH_CLOUDFLARE
        resolve() shouldBe "192.0.2.1"
        selected = PREF_DOH_QUAD9
        resolve() shouldBe "192.0.2.4"
        selected = PREF_DOH_CLOUDFLARE
        resolve() shouldBe "192.0.2.1"
        selected = -1
        resolve() shouldBe "127.0.0.1"
        created shouldBe listOf(PREF_DOH_CLOUDFLARE, PREF_DOH_QUAD9)
    }

    @Test
    fun `only LAN names and literals bypass public DoH and failures never fall back`() {
        selected = PREF_DOH_QUAD9
        val dns = DynamicDohDns(preferences, system) { Dns { throw UnknownHostException(it) } }
        listOf(
            "127.0.0.1", "10.0.0.1", "192.0.2.1", "::1", "[2001:db8::1]", "::ffff:192.0.2.1",
            "localhost", "service.localhost", "nas", "nas.", "NAS.LOCAL.", "media.lan", "home.arpa", "a.home.arpa",
        ).forEach { dns.lookup(it) shouldBe systemAnswer }
        listOf("cdn.example.org", "nas.lan.example", "localhost.example").forEach {
            shouldThrow<UnknownHostException> { dns.lookup(it) }
        }
    }

    @Test
    fun `real provider selection uses the expected HTTPS endpoints without external requests`() {
        val endpoints = ConcurrentHashMap.newKeySet<String>()
        val bootstrap = OkHttpClient.Builder().addInterceptor {
            endpoints += it.request().url.host
            throw UnknownHostException("offline")
        }.build()
        val dns = DynamicDohDns(preferences, bootstrap)
        dns.lookup("localhost") shouldBe Dns.SYSTEM.lookup("localhost")
        for ((id, endpoint) in listOf(PREF_DOH_CLOUDFLARE to "cloudflare-dns.com", PREF_DOH_QUAD9 to "dns.quad9.net")) {
            endpoints.clear()
            selected = id
            shouldThrow<UnknownHostException> { dns.lookup("cdn.example.org") }
            endpoints shouldBe setOf(endpoint)
        }
    }
}
