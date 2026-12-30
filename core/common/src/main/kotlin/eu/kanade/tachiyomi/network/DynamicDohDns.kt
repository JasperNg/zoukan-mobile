package eu.kanade.tachiyomi.network

import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.UnknownHostException

/** Shared by existing clients and the media proxy. Only new lookups consult the current setting. */
class DynamicDohDns internal constructor(
    private val preferences: NetworkPreferences,
    private val system: Dns,
    private val provider: (Int) -> Dns,
) : Dns {
    constructor(preferences: NetworkPreferences, bootstrapClient: OkHttpClient) :
        this(preferences, Dns.SYSTEM, bootstrapClient::dohResolver)

    private val providers = mutableMapOf<Int, Dns>()

    override fun lookup(hostname: String): List<InetAddress> {
        val id = preferences.dohProvider.get()
        if (id == -1 || hostname.isLocalHostOrLiteral()) return system.lookup(hostname)
        val resolver = synchronized(providers) { providers.getOrPut(id) { provider(id) } }
        return resolver.lookup(hostname)
    }
}

private fun String.isLocalHostOrLiteral(): Boolean {
    val host = trimEnd('.').lowercase()
    return '.' !in host || ':' in host || host == "home.arpa" ||
        host.endsWith(".local") || host.endsWith(".localhost") ||
        host.endsWith(".lan") || host.endsWith(".home.arpa") ||
        (IPV4.matches(host) && host.split('.').all { it.toInt() <= 255 })
}

private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

private fun OkHttpClient.dohResolver(id: Int): Dns {
    val builder = newBuilder()
    return when (id) {
        PREF_DOH_CLOUDFLARE -> builder.dohCloudflare()
        PREF_DOH_ADGUARD -> builder.dohAdGuard()
        PREF_DOH_QUAD9 -> builder.dohQuad9()
        PREF_DOH_ALIDNS -> builder.dohAliDNS()
        PREF_DOH_DNSPOD -> builder.dohDNSPod()
        PREF_DOH_360 -> builder.doh360()
        PREF_DOH_QUAD101 -> builder.dohQuad101()
        PREF_DOH_MULLVAD -> builder.dohMullvad()
        PREF_DOH_CONTROLD -> builder.dohControlD()
        PREF_DOH_NJALLA -> builder.dohNajalla()
        PREF_DOH_SHECAN -> builder.dohShecan()
        else -> throw UnknownHostException("Unknown DNS over HTTPS provider $id")
    }.build().dns
}
