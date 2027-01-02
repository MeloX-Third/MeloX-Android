package com.lladlam.melox.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities as Caps
import android.net.NetworkRequest
import java.io.IOException
import java.net.*
import javax.net.SocketFactory
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

internal enum class ProxyScope { All, MusicOnly, Direct }
internal enum class ProxyLine { System, HTTP, SOCKS5 }
internal data class ProxyPolicy(
    val scope: ProxyScope = ProxyScope.All, val line: ProxyLine = ProxyLine.System,
    val host: String = "", val port: Int = 0,
) {
    val custom get() = scope != ProxyScope.Direct && line != ProxyLine.System
    val pinProcess get() = scope == ProxyScope.Direct || custom
    fun routed(name: String): Boolean {
        val h = name.lowercase().trimEnd('.')
        return when (scope) {
            ProxyScope.Direct -> false
            ProxyScope.All -> true
            ProxyScope.MusicOnly -> musicHosts.any { h == it || h.endsWith(".$it") }
        }
    }
    val type get() = if (line == ProxyLine.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
    companion object {
        private val musicHosts = setOf("youtube.com", "youtube-nocookie.com", "youtu.be", "ytimg.com",
            "googlevideo.com", "youtubei.googleapis.com", "youtube.googleapis.com", "yt3.ggpht.com",
            "yt3.googleusercontent.com", "spotify.com", "spotify.net", "spotifycdn.com", "scdn.co",
            "spotifycdn.net", "spotify.link", "pscdn.co", "spoti.fi", "spotify.map.fastly.net")
        fun server(raw: String, number: String): Pair<String, Int>? {
            val port = number.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val input = raw.trim()
            if (input.isBlank() || input.length > 253 || input.any { it.isWhitespace() || it in "/?#@%\\" }) return null
            val host = runCatching { HttpUrl.Builder().scheme("http").host(input).build().host }.getOrNull() ?: return null
            if (':' !in host && host.split('.').any { !it.matches(Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) }) return null
            return host to port
        }
    }
}

/** The policy is fixed for the process lifetime so pooled sockets never change policy. */
internal object MeloXProxy {
    @Volatile var policy = ProxyPolicy()
        private set
    private var manager: ConnectivityManager? = null
    private fun prefs(context: Context) = context.getSharedPreferences("melox_network_routes", Context.MODE_PRIVATE)
    fun read(context: Context): ProxyPolicy = with(prefs(context)) {
        val scope = ProxyScope.entries.find { it.name == getString("scope", null) } ?: ProxyScope.All
        val line = ProxyLine.entries.find { it.name == getString("line", null) } ?: ProxyLine.System
        ProxyPolicy(scope, line, getString("host", "").orEmpty(), getInt("port", 0))
    }
    fun save(context: Context, value: ProxyPolicy) {
        require(!value.custom || ProxyPolicy.server(value.host, value.port.toString()) != null)
        prefs(context).edit().putString("scope", value.scope.name).putString("line", value.line.name)
            .putString("host", value.host).putInt("port", value.port).apply()
    }

    fun install(context: Context) {
        policy = read(context)
        com.metrolist.innertube.InnerTubeTransport.configure = { configure(it) }
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        manager = cm
        if (policy.pinProcess) {
            // Also cover native clients (librespot) and SOCKS sockets opened outside OkHttp.
            fun refresh() {
                val net = directNetwork() ?: return // never explicitly unbind to the VPN
                runCatching { if (cm.boundNetworkForProcess != net) cm.bindProcessToNetwork(net) }
            }
            refresh()
            val request = NetworkRequest.Builder().addCapability(Caps.NET_CAPABILITY_INTERNET)
                .addCapability(Caps.NET_CAPABILITY_NOT_VPN).build()
            runCatching {
                cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                    override fun onLost(network: Network) = refresh()
                    override fun onCapabilitiesChanged(network: Network, caps: Caps) = refresh()
                })
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun directNetwork(): Network? = runCatching {
        val cm = manager ?: return null
        val active = cm.activeNetwork
        cm.allNetworks.mapNotNull { net ->
            val c = cm.getNetworkCapabilities(net) ?: return@mapNotNull null
            if (c.hasTransport(Caps.TRANSPORT_VPN) || !c.hasCapability(Caps.NET_CAPABILITY_NOT_VPN) ||
                !c.hasCapability(Caps.NET_CAPABILITY_INTERNET) || !c.hasCapability(Caps.NET_CAPABILITY_VALIDATED)) return@mapNotNull null
            net to when {
                net == active -> 4
                c.hasTransport(Caps.TRANSPORT_ETHERNET) -> 3
                c.hasTransport(Caps.TRANSPORT_WIFI) -> 2
                else -> 1
            }
        }.maxByOrNull { it.second }?.first
    }.getOrNull()

    private fun requireDirect() = directNetwork() ?: throw UnknownHostException("未找到可用的非 VPN 网络，请检查 VPN 分应用设置")
    fun checkBinding() {
        if (!policy.pinProcess) return
        val net = requireDirect()
        if (manager?.boundNetworkForProcess != net) throw IOException("无法绑定直连网络，请检查系统 VPN 限制")
    }
    private fun direct(host: String) = policy.pinProcess || !policy.routed(host)
    fun resolve(host: String): List<InetAddress> {
        val answers = if (direct(host)) requireDirect().getAllByName(host).toList() else Dns.SYSTEM.lookup(host)
        // Keep the exact host even for shared CDN addresses; getHostString must not perform reverse DNS.
        return answers.map { InetAddress.getByAddress(host, it.address) }
    }

    fun configure(builder: OkHttpClient.Builder, guarded: Boolean = false) {
        val rules = policy
        if (rules.scope == ProxyScope.All && !rules.custom) return
        if (!guarded) {
            builder.dns(Dns(::resolve))
            builder.proxySelector(RouteSelector(rules))
        }
        builder.socketFactory(RouteSockets)
        if (rules.pinProcess) builder.addInterceptor { chain -> checkBinding(); chain.proceed(chain.request()) }
        // Do not coalesce two different hosts on a single HTTP/2 connection across routes.
        if (rules.scope == ProxyScope.MusicOnly && !rules.custom) builder.protocols(listOf(okhttp3.Protocol.HTTP_1_1))
    }

    private object RouteSockets : SocketFactory() {
        override fun createSocket(): Socket = object : Socket(Proxy.NO_PROXY) {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val dest = endpoint as? InetSocketAddress ?: throw IOException("无效网络地址")
                if (direct(dest.hostString) && dest.address?.isLoopbackAddress != true) {
                    try { requireDirect().bindSocket(this) }
                    catch (e: SecurityException) { throw IOException("系统不允许绕过 VPN", e) }
                }
                super.connect(endpoint, timeout)
            }
        }
        override fun createSocket(host: String, port: Int) = createSocket(resolve(host).first(), port)
        override fun createSocket(host: InetAddress, port: Int) = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) = createSocket(resolve(host).first(), port, local, localPort)
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) = createSocket().apply {
            bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port))
        }
    }
}

/** Return one route only. A failed manual server must not trigger a direct retry. */
internal class RouteSelector(private val rules: ProxyPolicy) : ProxySelector() {
    override fun select(uri: URI): List<Proxy> {
        val host = uri.host ?: return listOf(Proxy.NO_PROXY)
        if (!rules.custom || !rules.routed(host) || host.equals("localhost", true) ||
            host == "127.0.0.1" || host == "[::1]") return listOf(Proxy.NO_PROXY)
        return listOf(Proxy(rules.type, InetSocketAddress.createUnresolved(rules.host, rules.port)))
    }
    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
}
