package de.limoderkater.tv.data.network

import de.limoderkater.tv.BuildConfig
import de.limoderkater.tv.data.settings.AppSettings
import de.limoderkater.tv.data.settings.DohMode
import de.limoderkater.tv.data.settings.ProxyMode
import de.limoderkater.tv.data.settings.SettingsStore
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Liefert den OkHttp-Client passend zu den aktuellen Netzwerkeinstellungen.
 * Als Call.Factory übergeben, wirkt eine geänderte Einstellung ohne App-Neustart.
 */
@Singleton
class HttpClients @Inject constructor(private val settings: SettingsStore) : Call.Factory {

    private data class NetworkKey(
        val timeout: Int, val userAgent: String, val doh: DohMode, val dohUrl: String,
        val proxy: ProxyMode, val host: String, val port: Int, val user: String, val password: String,
    )

    private val pool = ConnectionPool(8, 2, TimeUnit.MINUTES)
    @Volatile private var cached: Pair<NetworkKey, OkHttpClient>? = null

    val client: OkHttpClient
        get() {
            val s = settings.state.value
            val key = s.networkKey()
            cached?.let { (k, c) -> if (k == key) return c }
            return synchronized(this) {
                cached?.takeIf { it.first == key }?.second ?: build(s).also { cached = key to it }
            }
        }

    override fun newCall(request: Request): Call = client.newCall(request)

    val userAgent: String get() = settings.state.value.userAgent.ifBlank { DEFAULT_USER_AGENT }

    private fun AppSettings.networkKey() =
        NetworkKey(timeoutSeconds, userAgent, dohMode, dohUrl, proxyMode, proxyHost, proxyPort, proxyUser, proxyPassword)

    private fun build(s: AppSettings): OkHttpClient {
        val timeout = s.timeoutSeconds.coerceIn(5, 120).toLong()
        val builder = OkHttpClient.Builder()
            .connectionPool(pool)
            // Vier Multi-Screen-Streams plus Logos vom selben Server dürfen sich nicht blockieren.
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 12 })
            .connectTimeout(timeout, TimeUnit.SECONDS)
            .readTimeout(timeout, TimeUnit.SECONDS)
            .writeTimeout(timeout, TimeUnit.SECONDS)
            .addInterceptor(Interceptor { chain ->
                val request = chain.request()
                chain.proceed(
                    if (request.header("User-Agent") != null) request
                    else request.newBuilder().header("User-Agent", userAgent).build(),
                )
            })

        if (s.proxyMode != ProxyMode.AUS && s.proxyHost.isNotBlank() && s.proxyPort in 1..65535) {
            val type = if (s.proxyMode == ProxyMode.SOCKS) Proxy.Type.SOCKS else Proxy.Type.HTTP
            builder.proxy(Proxy(type, InetSocketAddress.createUnresolved(s.proxyHost.trim(), s.proxyPort)))
            if (s.proxyUser.isNotBlank()) {
                if (type == Proxy.Type.HTTP) {
                    builder.proxyAuthenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) null
                        else response.request.newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(s.proxyUser, s.proxyPassword)).build()
                    }
                } else {
                    // SOCKS-Anmeldung kennt Java nur global; wir antworten ausschließlich für diesen Proxy.
                    java.net.Authenticator.setDefault(object : java.net.Authenticator() {
                        override fun getPasswordAuthentication(): PasswordAuthentication? =
                            if (requestingHost == s.proxyHost.trim() && requestingPort == s.proxyPort) {
                                PasswordAuthentication(s.proxyUser, s.proxyPassword.toCharArray())
                            } else null
                    })
                }
            }
        }

        val dohUrl = when (s.dohMode) {
            DohMode.AUS -> null
            DohMode.CLOUDFLARE -> "https://cloudflare-dns.com/dns-query"
            DohMode.GOOGLE -> "https://dns.google/dns-query"
            DohMode.QUAD9 -> "https://dns.quad9.net/dns-query"
            DohMode.EIGENER -> s.dohUrl.trim()
        }?.toHttpUrlOrNull()
        if (dohUrl != null) {
            // Lokale Portale (z. B. 192.168.x.x oder nas.local) löst weiterhin das System auf.
            builder.dns(DnsOverHttps.Builder().client(builder.build()).url(dohUrl).resolvePrivateAddresses(true).build())
        }
        return builder.build()
    }

    companion object {
        val DEFAULT_USER_AGENT = "LimoDerKater/${BuildConfig.VERSION_NAME} (Android TV)"
    }
}
