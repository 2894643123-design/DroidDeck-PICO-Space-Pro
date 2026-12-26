package com.droiddeck.launcher.pico

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.oviron.libmihomo.Clash
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow

internal object PicoClash {
    data class Overview(
        val subscribed: Boolean = false,
        val globalOnly: Boolean = false,
        val updated: Long = 0,
        val groups: List<PicoClashProfile.Group> = emptyList(),
        val selected: Map<String, String> = emptyMap(),
    )
    data class Record(
        val yaml: String,
        val url: String? = null,
        val globalOnly: Boolean = false,
        val updated: Long = 0,
        val selected: Map<String, String> = emptyMap(),
    )

    val status = MutableStateFlow(PicoNetwork.Snapshot())
    val overview = MutableStateFlow(Overview())
    private val queue = Executors.newSingleThreadExecutor()
    private var profile: Record? = null
    private var initialized = false

    private fun storage(context: Context) =
        android.util.AtomicFile(File(context.noBackupFilesDir, "pico-clash-profile.json"))

    private fun save(context: Context, record: Record) {
        val atomic = storage(context)
        val json = JSONObject().put("yaml", record.yaml).put("url", record.url ?: JSONObject.NULL)
            .put("global-only", record.globalOnly).put("updated", record.updated)
            .put("selected", JSONObject(record.selected))
        val out = atomic.startWrite()
        try {
            out.write(json.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    private fun restore(context: Context): Record? {
        val atomic = storage(context)
        if (!atomic.baseFile.exists()) return null
        val raw = atomic.readFully()
        require(raw.size <= PicoClashProfile.LIMIT * 8)
        val json = JSONObject(raw.toString(Charsets.UTF_8))
        val source = if (json.isNull("url")) null else json.getString("url")
        source?.let(PicoClashSubscription::validate)
        val yaml = json.getString("yaml")
        val selected = json.optJSONObject("selected") ?: JSONObject()
        return Record(yaml, source, json.optBoolean("global-only"), json.optLong("updated"),
            selected.keys().asSequence().associateWith { selected.getString(it) })
    }

    private fun resolved(record: Record, old: Map<String, String> = record.selected): Record {
        val selected = PicoClashProfile.groups(record.yaml).mapNotNull { group ->
            val name = old[group.name]?.takeIf { it in group.choices } ?: group.choices.firstOrNull()
            name?.let { group.name to it }
        }.toMap()
        return record.copy(selected = selected)
    }

    private fun publish(record: Record?) {
        profile = record
        overview.value = record?.let {
            Overview(it.url != null, it.globalOnly, it.updated, PicoClashProfile.groups(it.yaml), it.selected)
        } ?: Overview()
    }

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        status.value = PicoNetwork.Snapshot("正在读取本地订阅", busy = true)
        queue.execute {
            val result = runCatching { restore(app)?.let { resolved(it) } }
            synchronized(this) {
                publish(result.getOrNull())
                status.value = PicoNetwork.Snapshot(
                    if (result.isFailure) "保存的配置无法读取，请重新导入"
                    else if (profile != null) "配置已就绪"
                    else "未导入配置",
                    ready = profile != null,
                )
            }
        }
    }

    @Synchronized
    private fun replace(context: Context, keepSelections: Boolean, fetch: () -> Record) {
        if (status.value.busy || status.value.connected) return
        val app = context.applicationContext
        val previous = profile
        status.value = PicoNetwork.Snapshot("正在下载或检查 Clash 配置", busy = true)
        queue.execute {
            val result = runCatching {
                val incoming = fetch()
                val record = resolved(incoming, if (keepSelections) previous?.selected.orEmpty() else emptyMap())
                save(app, record)
                record
            }
            synchronized(this) {
                result.getOrNull()?.let(::publish)
                status.value = if (result.isSuccess)
                    PicoNetwork.Snapshot("配置已就绪，可选择节点并连接", ready = true)
                else PicoNetwork.Snapshot(
                    if (previous == null) "导入失败：请检查网络及 Clash YAML 格式"
                    else "导入或更新失败，已保留原配置",
                    ready = previous != null,
                )
            }
        }
    }

    @Synchronized
    fun load(context: Context, uri: Uri) {
        if (uri.scheme != "content") return
        replace(context, false) {
            val yaml = context.contentResolver.openInputStream(uri)?.use { PicoClashProfile.read(it) }
                ?: error("No content")
            Record(yaml, updated = System.currentTimeMillis())
        }
    }

    @Synchronized
    fun subscribe(context: Context, url: String, globalOnly: Boolean) {
        replace(context, false) {
            Record(PicoClashSubscription.download(url, globalOnly), url.trim(), globalOnly, System.currentTimeMillis())
        }
    }

    @Synchronized
    fun refresh(context: Context) {
        val record = profile ?: return
        val url = record.url ?: return
        replace(context, true) {
            record.copy(yaml = PicoClashSubscription.download(url, record.globalOnly), updated = System.currentTimeMillis())
        }
    }

    @Synchronized
    fun select(context: Context, group: String, node: String) {
        val current = profile ?: return
        if (status.value.busy || status.value.connected ||
            overview.value.groups.none { it.name == group && node in it.choices }) return
        val app = context.applicationContext
        val next = current.copy(selected = current.selected + (group to node))
        status.value = PicoNetwork.Snapshot("正在保存节点选择", busy = true)
        queue.execute {
            val success = runCatching { save(app, next) }.isSuccess
            synchronized(this) {
                if (success) publish(next)
                status.value = PicoNetwork.Snapshot(
                    if (success) "节点已选择，连接后生效" else "保存失败，保留原选择", ready = true)
            }
        }
    }

    @Synchronized
    fun connect(context: Context) {
        if (status.value.busy || profile == null || VpnService.prepare(context) != null ||
            PicoNetwork.networkInfo(context).second) return
        status.value = PicoNetwork.Snapshot("正在连接 Clash", busy = true)
        runCatching { context.startForegroundService(Intent(context, PicoClashService::class.java)) }
            .onFailure { status.value = PicoNetwork.Snapshot("系统无法启动 Clash VPN", ready = true) }
    }

    @Synchronized
    fun current(): Record? = profile

    @Synchronized
    fun disconnect(context: Context) {
        if (status.value.busy || !status.value.connected) return
        status.value = status.value.copy(phase = "正在断开", busy = true)
        context.stopService(Intent(context, PicoClashService::class.java))
    }

    @Synchronized
    fun stopped(reason: String) {
        status.value = PicoNetwork.Snapshot(reason, ready = profile != null)
    }

    @Synchronized
    fun clear(context: Context) {
        if (status.value.busy || status.value.connected) return
        storage(context).delete()
        publish(null)
        status.value = PicoNetwork.Snapshot()
    }
}
class PicoClashService : VpnService() {
    private val main = Handler(Looper.getMainLooper())
    private var active = false
    private var finished = false
    private var config: File? = null
    private var started = false
    private val timeout = Runnable { fail("Clash 初始化超时") }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (started || finished) return START_NOT_STICKY
        started = true
        val profile = PicoClash.current()
        if (profile == null || prepare(this) != null) {
            fail("请重新导入配置并允许系统 VPN")
            return START_NOT_STICKY
        }
        try {
            val channel = NotificationChannel("pico-clash","DroidDeck Clash VPN",NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            startForeground(4516, Notification.Builder(this,channel.id)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("DroidDeck Clash VPN")
                .setContentText("仅代理 DroidDeck 的流量")
                .setOngoing(true).build())
            val home = File(cacheDir,"pico-clash").apply { mkdirs() }
            config = File(home,"config.yaml").also { it.writeText(profile.yaml) }
            Clash.load(applicationInfo.nativeLibraryDir)
            check(Clash.bridgeABI() == Clash.EXPECTED_BRIDGE_ABI)
            val params = JSONObject().put("home-dir",home.absolutePath)
                .put("version", Build.VERSION.SDK_INT).toString()
            main.postDelayed(timeout, 20_000)
            Clash.quickSetup(params, JSONObject().put("selected-map", JSONObject(profile.selected)).toString()) { result ->
                main.post {
                    if (!finished) {
                        main.removeCallbacks(timeout)
                        config?.delete()
                        config = null
                        if (result.isNullOrEmpty()) startTunnel() else fail("Clash 内核拒绝了配置")
                    }
                }
            }
        } catch (_: Exception) {
            fail("Clash 初始化失败")
        } catch (_: LinkageError) {
            fail("此设备无法加载 Clash 内核")
        }
        return START_NOT_STICKY
    }

    private fun startTunnel() {
        try {
            check(prepare(this) == null && !PicoNetwork.networkInfo(this).second)
            val tun = Builder().setSession("DroidDeck Clash").setMtu(1400)
                .addAddress("172.19.0.1",30)
                .addRoute("0.0.0.0",0)
                .addDnsServer("172.19.0.2")
                .addAllowedApplication(packageName)
                .establish() ?: error("Missing TUN")
            val fd = tun.detachFd()
            check(Clash.startTUN(fd, { socket -> protect(socket) }, { _, _, _, _ -> "" },
                "droiddeck", "gvisor", "172.19.0.1/30", "172.19.0.2", 1400) == null)
            active = true
            PicoClash.status.value = PicoNetwork.Snapshot("Clash VPN 已连接 · 仅 DroidDeck", connected = true)
        } catch (_: Exception) {
            fail("Clash TUN 启动失败")
        } catch (_: LinkageError) {
            fail("此设备无法启动 Clash TUN")
        }
    }

    override fun onRevoke() {
        main.post { fail("系统已断开 Clash VPN") }
        super.onRevoke()
    }

    private fun fail(reason: String) {
        finish(reason)
        stopSelf()
    }

    private fun finish(reason: String) {
        if (finished) return
        finished = true
        main.removeCallbacks(timeout)
        if (active) runCatching { Clash.stopTun() }
        active = false
        config?.delete()
        config = null
        PicoClash.stopped(reason)
    }

    override fun onDestroy() {
        finish("Clash 已断开")
        super.onDestroy()
    }
}

