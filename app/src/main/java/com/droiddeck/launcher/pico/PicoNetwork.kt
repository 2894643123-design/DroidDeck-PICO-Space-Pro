package com.droiddeck.launcher.pico

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.Interface
import java.io.InputStream
import java.net.Inet4Address
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow

internal object PicoNetwork {
    const val UU = "com.netease.uu"
    const val ROUTER = "com.netease.uurouter"
    const val REMOTE = "com.netease.uuremote"
    const val WEBSITE = "https://uu.163.com/"
    data class Snapshot(val phase: String = "未导入配置", val ready: Boolean = false,
                        val busy: Boolean = false, val connected: Boolean = false, val traffic: String = "")
    data class Local(val available: Boolean = false, val type: String = "未检测到局域网",
                     val ip: String? = null, val gateway: String? = null, val vpn: Boolean = false)
    val status = MutableStateFlow(Snapshot())
    private val queue = Executors.newSingleThreadExecutor { Thread(it,"PICO-network").apply { isDaemon=true } }
    @Volatile private var pending: Config? = null
    private var backend: GoBackend? = null
    private val tunnel = object : Tunnel {
        override fun getName() = "DD-Space"
        override fun onStateChange(newState: Tunnel.State) {
            if (newState == Tunnel.State.DOWN) status.value = Snapshot("已断开，配置已释放")
            if (newState == Tunnel.State.UP) status.value = Snapshot("通道已开启，等待握手",connected = true)
        }
    }

    fun installed(context: Context, id: String) =
        runCatching { context.packageManager.getApplicationInfo(id,0).enabled }.getOrDefault(false)

    fun openUu(context: Context, id: String): Boolean {
        if (id != UU && id != ROUTER) return false
        val client = context.packageManager.getLaunchIntentForPackage(id)
        val intent = client ?: Intent(Intent.ACTION_VIEW,Uri.parse(WEBSITE))
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun networkInfo(context: Context): Pair<String, Boolean> {
        val service = context.getSystemService(ConnectivityManager::class.java)
        val net = service?.activeNetwork ?: return "未连接网络" to false
        val capabilities = service.getNetworkCapabilities(net)
        val vpn = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val ip = service.getLinkProperties(net)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && !it.address.isLoopbackAddress
        }?.address?.hostAddress
        return (ip ?: "网络已连接") to vpn
    }

    @Suppress("DEPRECATION")
    fun local(context: Context): Local {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return Local()
        val active = manager.activeNetwork
        val vpn = active != null &&
            manager.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val networks = (listOfNotNull(active) + manager.allNetworks).distinct()
        for (network in networks) {
            val caps = manager.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "以太网"
                else -> continue
            }
            val props = manager.getLinkProperties(network) ?: continue
            val ip = props.linkAddresses.firstOrNull {
                it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress
            }?.address?.hostAddress
            val gateway = props.routes.firstOrNull {
                it.isDefaultRoute && it.gateway is Inet4Address && it.gateway?.isAnyLocalAddress == false
            }?.gateway?.hostAddress
            if (ip != null) return Local(true,type,ip,gateway,vpn)
        }
        return Local(vpn = vpn)
    }

    internal fun scoped(input: InputStream, applicationId: String): Config {
        val bytes = ByteArray(65537)
        var length = 0
        try {
            while (length < bytes.size) {
                val count = input.read(bytes,length,bytes.size-length)
                if (count < 0) break
                length += count
            }
            require(length in 1..65536)
            val incoming = Config.parse(bytes.inputStream(0,length))
            require(incoming.peers.any { it.endpoint.isPresent && it.allowedIps.isNotEmpty() })
            val source = incoming.`interface`
            require(source.addresses.isNotEmpty())
            val local = Interface.Builder()
                .setKeyPair(source.keyPair)
                .addAddresses(source.addresses)
                .addDnsServers(source.dnsServers)
                .addDnsSearchDomains(source.dnsSearchDomains)
                .includeApplication(applicationId)
            if (source.mtu.isPresent) local.setMtu(source.mtu.get())
            return Config.Builder().setInterface(local.build()).addPeers(incoming.peers).build()
        } finally { bytes.fill(0) }
    }

    @Synchronized
    fun load(context: Context, uri: Uri) {
        if (status.value.busy || status.value.connected || uri.scheme != "content") return
        val app = context.applicationContext
        pending = null
        status.value = Snapshot("正在检查配置", busy=true)
        queue.execute {
            try {
                val config = app.contentResolver.openInputStream(uri)?.use { scoped(it,app.packageName) }
                pending = requireNotNull(config)
                status.value = Snapshot("配置就绪 · 仅本应用",ready=true)
            } catch (_: Exception) {
                status.value = Snapshot("读取失败，请选择有效的 WireGuard .conf 文件")
            }
        }
    }

    @Synchronized
    fun connect(context: Context) {
        val app = context.applicationContext
        if (pending == null || !status.value.ready || status.value.busy) return
        if (networkInfo(app).second || VpnService.prepare(app) != null) {
            status.value = Snapshot("请先断开其他 VPN 并批准系统连接请求", ready=true)
            return
        }
        status.value = Snapshot("正在连接",busy=true)
        queue.execute {
            try {
                val active = backend ?: GoBackend(app).also { backend=it }
                check(!networkInfo(app).second && VpnService.prepare(app) == null)
                check(active.setState(tunnel,Tunnel.State.UP,pending) == Tunnel.State.UP)
            } catch (_: Exception) {
                status.value = Snapshot("连接失败，请检查系统 VPN 支持、网关和配置")
            } catch (_: LinkageError) {
                status.value = Snapshot("此系统无法加载 WireGuard")
            } finally { pending = null }
        }
    }

    fun refresh() {
        if (!status.value.connected || status.value.busy) return
        queue.execute {
            val active = backend ?: return@execute
            runCatching {
                if (active.getState(tunnel) != Tunnel.State.UP) {
                    status.value = Snapshot("通道已断开")
                    return@execute
                }
                val stats = active.getStatistics(tunnel)
                val last = stats.peers().maxOfOrNull { stats.peer(it)?.latestHandshakeEpochMillis() ?: 0L } ?: 0L
                val label = if (last == 0L) "通道已开启，等待握手"
                    else "上次握手 ${((System.currentTimeMillis()-last)/1000).coerceAtLeast(0)} 秒前"
                if (status.value.connected) status.value = Snapshot(label,connected = true,
                    traffic = "接收 ${stats.totalRx()/1024} KiB   ·   发送 ${stats.totalTx()/1024} KiB")
            }
        }
    }

    @Synchronized
    fun clear() {
        if (status.value.busy) return
        pending = null
        if (!status.value.connected) {
            status.value = Snapshot()
            return
        }
        status.value = Snapshot("正在断开",busy=true,connected=true)
        queue.execute {
            try {
                backend?.setState(tunnel,Tunnel.State.DOWN,null)
                status.value = Snapshot("已断开，配置已释放")
            } catch (_: Exception) {
                status.value = Snapshot("断开失败，可从系统 VPN 设置断开",connected=true)
            }
        }
    }
}
