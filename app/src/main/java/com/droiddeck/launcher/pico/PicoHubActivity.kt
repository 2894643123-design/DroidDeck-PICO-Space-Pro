package com.droiddeck.launcher.pico

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.droiddeck.launcher.FrontEndActivity
import com.droiddeck.launcher.QuestXrActivity
import com.droiddeck.launcher.SessionActivity
import com.droiddeck.launcher.agent.AgentAccess
import com.droiddeck.launcher.core.PhantomProcessLimit
import com.droiddeck.launcher.core.PhantomProcessStatus
import com.droiddeck.launcher.frontend.GameLaunchIntent
import com.droiddeck.launcher.runtime.LinuxRuntime
import com.droiddeck.launcher.session.Onboarding
import com.droiddeck.launcher.session.SteamClientPrefetch
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionPhase
import com.droiddeck.launcher.session.SessionState
import com.droiddeck.launcher.session.SessionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PicoHubActivity : ComponentActivity() {
    private var revision by mutableIntStateOf(0)
    private var asking: String? = null
    private var selectedNetwork = false
    private var supplied by mutableStateOf<List<Uri>>(emptyList())
    private var shareHandled = false
    private val featurePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val key = asking
        if (key != null) PicoFeatures.prefs(this).edit().putBoolean(key,allowed).apply()
        if (!allowed) notifyUser("未授权，已保留其他功能")
        asking = null
        revision++
    }
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        SessionPrefs.setMicEnabled(this, allowed)
        if (!allowed) notifyUser("未授权麦克风，Steam 游戏不能使用头显声音输入")
        refreshFacts()
    }
    internal fun setHeadsetMicrophone(enabled: Boolean) {
        if (SessionState.running || SessionState.phase == SessionPhase.STOPPING) {
            notifyUser("请先结束 Steam 会话，重新启动后麦克风生效")
            return
        }
        if (enabled && !PicoFeatures.granted(this, android.Manifest.permission.RECORD_AUDIO)) {
            SessionPrefs.setMicAsked(this)
            microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
        } else {
            SessionPrefs.setMicEnabled(this, enabled)
            refreshFacts()
        }
    }

    private val files = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val chosen = selected(data)
        if (chosen.isEmpty()) { notifyUser("没有收到可读取的文件"); return@registerForActivityResult }
        if (selectedNetwork && chosen.size == 1) PicoClash.load(this,chosen.first())
        else if (!selectedNetwork) PicoPackages.importFiles(this,chosen)
        else notifyUser("请只选择一个 Clash YAML 配置")
    }
    private val vpnDialog = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) connectVpn() else notifyUser("未连接 VPN")
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        PicoClash.initialize(this)
        selectedNetwork = state?.getBoolean("network") == true
        asking = state?.getString("asking")
        val external = intent.action in listOf(Intent.ACTION_VIEW,Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE)
        shareHandled = state?.getBoolean("shareHandled") == true
        if (external && !shareHandled) {
            supplied = selected(intent)
            if (supplied.isEmpty()) { notifyUser("请选择一到四个可读取的文件"); finish(); return }
        }
        setContent {
            PicoHub(this, revision, external || intent.getBooleanExtra("configure",false),supplied.size) { network ->
                val selection = supplied
                shareHandled = true
                supplied = emptyList()
                when (network) {
                    null -> finish()
                    true -> if (selection.size == 1) PicoClash.load(this,selection.single())
                    false -> PicoPackages.importFiles(this,selection)
                }
            }
        }
        if (!external && state == null && intent.component?.className == PicoHubActivity::class.java.name &&
            intent.getBooleanExtra("installed",false)) {
            PicoPackages.progress.value.let {
                if (!it.running && it.percent == 100) PicoPackages.progress.compareAndSet(it, PicoPackages.Progress())
            }
            notifyUser("组件安装成功，已重新打开 DroidDeck")
        }
    }

    @Suppress("DEPRECATION")
    private fun selected(data: Intent): List<Uri> = runCatching {
        val uris = linkedSetOf<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip ->
            if (clip.itemCount > 4) return emptyList()
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
        }
        if (data.action == Intent.ACTION_SEND) data.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.add(it) }
        if (data.action == Intent.ACTION_SEND_MULTIPLE)
            data.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
        if (uris.size !in 1..4 || uris.any { it.scheme != "content" || it.authority.isNullOrBlank() ||
                it.authority?.startsWith(packageName) == true }) emptyList() else uris.toList()
    }.getOrDefault(emptyList())

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) { PicoProcessBudget.recoverIfIdle(applicationContext) }
        revision++
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putBoolean("network",selectedNetwork)
        out.putBoolean("shareHandled",shareHandled)
        out.putString("asking",asking)
        super.onSaveInstanceState(out)
    }

    internal fun notifyUser(message: String) = Toast.makeText(this,message,Toast.LENGTH_LONG).show()

    internal fun pick(network: Boolean = false) {
        selectedNetwork = network
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT,Intent.ACTION_GET_CONTENT)) {
            val intent = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,!network).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (runCatching { files.launch(intent) }.isSuccess) return
        }
        if (!network) {
            notifyUser("系统没有文件选择器，正在扫描下载目录和应用专用目录")
            PicoPackages.scan(this)
        } else notifyUser("请在文件管理器分享 .yaml 给 DroidDeck 空间版，再选择 VPN 配置")
    }

    internal fun refreshFacts() { revision++ }

    internal fun openWirelessSwitch() {
        val tool = "io.github.droiddeckspace.wireless"
        val launch = Intent(Intent.ACTION_MAIN).setClassName(tool, "$tool.SwitchActivity")
        if (runCatching { startActivity(launch) }.isFailure) openChildDeveloperSettings(wireless = true)
    }

    internal fun openChildDeveloperSettings(wireless: Boolean = false) {
        val developer = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            if (wireless) putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
            else if (PhantomProcessLimit.hasDeveloperToggle())
                putExtra(":settings:fragment_args_key", "disable_phantom_process_monitor")
        }
        if (runCatching { startActivity(developer) }.isSuccess) return
        val opened = runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }.isSuccess
        notifyUser(if (opened) "请在头显的系统设置中寻找开发者选项" else "无法打开系统设置，请从头显主页手动进入")
    }

    internal fun copyChildProcessCommand(restore: Boolean) {
        val copied = runCatching {
            val clipboard = getSystemService(ClipboardManager::class.java) ?: error("No clipboard")
            clipboard.setPrimaryClip(ClipData.newPlainText("DroidDeck ADB", PhantomProcessLimit.adbCommand(enabled = restore)))
        }.isSuccess
        notifyUser(if (copied) "命令已复制到头显，未执行" else "没能复制，请按屏幕抄写命令")
    }

    internal fun setDiagnosticCommands(enabled: Boolean) {
        AgentAccess.setCommandsEnabled(this, enabled)
        refreshFacts()
    }

    internal fun storageSettings() {
        val action = if (Build.VERSION.SDK_INT >= 30)
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        if (!openSettings(action)) appSettings()
    }

    private fun openSettings(action: String) = runCatching {
        startActivity(Intent(action, Uri.parse("package:$packageName")))
    }.isSuccess

    internal fun appSettings() {
        if (!openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)) notifyUser("请从系统设置打开应用权限")
    }

    internal fun saveControllerAlignment(setting: PicoControllerAlignment.Setting) {
        if (SessionState.running) { notifyUser("请先退出 SteamVR 和游戏会话"); return }
        PicoControllerAlignment.write(this, setting)
        refreshFacts()
        notifyUser("手柄对齐已保存，下次进入 SteamVR 生效")
    }

    internal fun chooseSetting(key: String, enable: Boolean, permission: String? = null) {
        if (enable && permission != null && !PicoFeatures.available(this,permission)) {
            asking = key
            featurePermission.launch(permission)
        } else {
            PicoFeatures.prefs(this).edit().putBoolean(key,enable).apply()
            revision++
        }
    }

    internal fun updateSettings(updates: Map<String,Int>) {
        val edit = PicoFeatures.prefs(this).edit()
        updates.forEach { (key,value) -> edit.putInt(key,value) }
        edit.apply()
        revision++
    }

    internal fun updates(enabled: Boolean) {
        PicoFeatures.setAutomaticUpdates(this,enabled)
        revision++
    }

    internal fun xbox() {
        if (SessionState.running) { notifyUser("请先结束游戏会话"); return }
        SessionPrefs.setSteamController(this,SessionPrefs.CONTROLLER_XBOX360)
        revision++
    }

    internal fun getSteam() {
        if (SessionState.running || PicoPackages.progress.value.running || Onboarding.active.value.isNotEmpty()) return
        PicoPackages.progress.value = PicoPackages.Progress()
        SteamClientPrefetch.start(this, { mb -> when {
            mb > 0 -> "从 Valve 下载 Steam · $mb MB"
            mb == 0 -> "正在安装 Steam 客户端"
            else -> "正在连接 Valve"
        } },
            "Steam 下载失败，请检查网络或选择个人离线包", afterInstall = PicoRestart::completed)
    }

    internal fun restore() {
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching { PicoPackages.restore(applicationContext) }.getOrDefault("恢复失败，请检查 Steam 组件")
            }
            notifyUser(message)
            revision++
        }
    }

    internal fun endPicoSession(expectedId: String) {
        if (SessionState.running && SessionState.sessionId == expectedId) {
            SessionService.stop(this)
            refreshFacts()
        }
    }

    internal fun openClient(target: String, calibrate: Boolean = false) {
        if (SessionState.phase == SessionPhase.STOPPING) { notifyUser(getString(com.droiddeck.launcher.R.string.pico_session_stopping)); return }
        if (PicoPackages.progress.value.running) { notifyUser("请等组件安装完成"); return }
        if (target == "cinema" && !PicoFeatures.nativeVr()) {
            notifyUser("请在 PICO 头显打开双手柄大屏")
            return
        }
        if (SessionState.running) {
            startActivity(Intent(this,SessionActivity::class.java).putExtra(PicoFeatures.START_CINEMA,target == "cinema"))
            return
        }
        if (PicoFeatures.headset()) {
            when (runCatching { PicoVrChatFps.apply(this) }.getOrDefault(PicoVrChatFps.Result.UNAVAILABLE)) {
                PicoVrChatFps.Result.CUSTOM -> notifyUser("VRChat 已有自定义启动参数，未覆盖")
                PicoVrChatFps.Result.UNAVAILABLE -> android.util.Log.i("DroidDeckPico", "VRChat VR FPS launch option unavailable; preserved existing settings")
                else -> Unit
            }
        }
        if (target == "cinema" && !SessionPrefs.builtinPad(this)) xbox()
        val next = Intent(this,FrontEndActivity::class.java)
        if (target == "vrc") {
            next.action = GameLaunchIntent.ACTION
            next.putExtra(GameLaunchIntent.EXTRA_APP_ID,PicoPackages.APP_ID)
        } else {
            next.action = Intent.ACTION_MAIN
            next.putExtra("pico_entry",target)
        }
        PicoControllerAlignment.requestPanel(calibrate && target == "steamvr")
        startActivity(next)
    }

    internal fun test(sensors: Boolean) {
        if (SessionState.running) { notifyUser("请先结束游戏会话再自检"); return }
        if (!PicoFeatures.nativeVr()) { notifyUser("请在 PICO 头显打开此功能"); return }
        PicoFeatures.lastTest.value = null
        val next = if (sensors) Intent(this,PicoSensorCheckActivity::class.java)
        else Intent(this,QuestXrActivity::class.java).putExtra(PicoFeatures.CINEMA,true).putExtra("pico_test",true)
        startActivity(next)
    }

    internal fun connectVpn() {
        if (PicoNetwork.networkInfo(this).second) { notifyUser("请先断开当前 VPN，避免覆盖其他连接"); return }
        runCatching {
            val prepare = VpnService.prepare(this)
            if (prepare == null) PicoClash.connect(this) else vpnDialog.launch(prepare)
        }.onFailure { notifyUser("系统暂时无法发起 VPN 授权") }
    }

    internal fun openLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
            .onFailure { notifyUser("无法打开浏览器") }
    }

    internal fun facts(): DeviceFacts {
        val free = filesDir.usableSpace / 1073741824L
        val runtime = LinuxRuntime.isInstalled(this)
        val arm = if (runtime) PicoPackages.armInstalled(this) else null
        val x64 = runtime && PicoPackages.installed(this)
        val scoped = x64 && PicoPackages.selected(this)
        val openXr = PicoNetwork.installed(this,"com.pico.xr.openxr_runtime") ||
            packageManager.hasSystemFeature("android.software.xr.api.openxr")
        return DeviceFacts(runtime,arm,x64,scoped,free,openXr,
            Build.VERSION.SDK_INT >= 30 && runCatching { Environment.isExternalStorageManager() }.getOrDefault(false),
            SessionState.running, runtime && !SteamClientPrefetch.installPending(this),
            PhantomProcessLimit.read(this), AgentAccess.commandsEnabled(this), SessionState.phase == SessionPhase.STOPPING,
            PicoHeadroom.read(this), com.droiddeck.launcher.core.WirelessAdbFix.hasPairedLoopback(this))
    }
}

internal data class DeviceFacts(
    val linux: Boolean = false,
    val arm: String? = null,
    val x64: Boolean = false,
    val scoped: Boolean = false,
    val free: Long = 0,
    val openXr: Boolean = false,
    val storage: Boolean = false,
    val running: Boolean = false,
    val steam: Boolean = false,
    val phantomStatus: PhantomProcessStatus? = null,
    val agentCommands: Boolean = false,
    val stopping: Boolean = false,
    val headroom: PicoHeadroom? = null,
    val localPairing: Boolean = false,
) {
    val ready get() = linux && arm != null
}
