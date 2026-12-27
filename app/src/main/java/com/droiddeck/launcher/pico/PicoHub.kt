package com.droiddeck.launcher.pico

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.core.PhantomProcessLimit
import com.droiddeck.launcher.core.PhantomProcessStatus
import com.droiddeck.launcher.session.Onboarding
import com.droiddeck.launcher.session.SessionPhase
import com.droiddeck.launcher.session.SessionPrefs
import com.droiddeck.launcher.session.SessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Sea = Color(0xff79efdc)
private val Ice = Color(0xffeff7ff)
private val Dim = Color(0xffaec3d9)
private val Panel = Color(0xff132338)
private val StrokeColor = Color(0xff294057)
private val Sky = Color(0xff93c9ff)
private val Night = Color(0xff091523)
private val Hint = Color(0xffffc882)
private val Block = RoundedCornerShape(20.dp)
private val Pill = RoundedCornerShape(13.dp)

@Composable
internal fun PicoImportEntry() {
    val app = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(Block).background(Panel)
        .clickable(role = Role.Button) {
            app.startActivity(Intent(app,PicoHubActivity::class.java).putExtra("configure",true))
        }.padding(18.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(15.dp)) {
        Icon(Icons.Rounded.FolderOpen,null,tint = Sea,modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f)) {
            Text("自主导入",color = Ice,fontSize = 18.sp,fontWeight = FontWeight.Bold)
            Note("Linux、双版本 Proton 和个人 Steam 离线包")
        }
        Icon(Icons.Rounded.ChevronRight,null,tint = Dim)
    }
}

@Composable
internal fun PicoHub(host: PicoHubActivity, revision: Int, fromConfig: Boolean, sharedCount: Int = 0,
                     receive: (Boolean?) -> Unit = {}) {
    var tab by rememberSaveable { mutableIntStateOf(if (fromConfig) 1 else 0) }
    var facts by remember { mutableStateOf(DeviceFacts()) }
    var budgetDialog by remember { mutableStateOf<PicoBudgetMode?>(null) }
    val openBudget: (PicoBudgetMode) -> Unit = { budgetDialog = it }
    var checked by remember { mutableStateOf(false) }
    val install by PicoPackages.progress.collectAsState()
    val other by Onboarding.active.collectAsState()
    val installing = install.running || other.isNotEmpty()
    LaunchedEffect(revision,install.running,other.isEmpty()) {
        facts = withContext(Dispatchers.IO) { host.facts() }
        checked = true
    }
    LaunchedEffect(facts.running, facts.stopping) {
        while (facts.running || facts.stopping) {
            delay(300)
            val running = SessionState.running
            val stopping = SessionState.phase == SessionPhase.STOPPING
            if (facts.running != running || facts.stopping != stopping) facts = facts.copy(running = running, stopping = stopping)
        }
    }
    BackHandler(enabled = tab != 0 && !fromConfig) { tab = 0 }
    MaterialTheme(colorScheme = darkColorScheme(primary = Sea,onPrimary = Night,background = Night,
        surface = Panel,onSurface = Ice,onBackground = Ice,outline = StrokeColor)) {
        budgetDialog?.let { mode ->
            ProcessBudgetDialog(host, revision, mode, facts.localPairing) { budgetDialog = null }
        }
        if (sharedCount > 0) AlertDialog(onDismissRequest = { receive(null) },
            title = { Text("导入分享的文件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Note("收到 $sharedCount 个文件。请选择用途，确认后才会读取。组件校验成功后会安装并自动重启应用。")
                    Launch("安装组件",Icons.Rounded.FolderOpen,true,checked && !installing && !facts.running,
                        Modifier.fillMaxWidth()) { tab = 1; receive(false) }
                    if (sharedCount == 1) Launch("导入 VPN 配置",Icons.Rounded.VpnLock,modifier = Modifier.fillMaxWidth()) {
                        tab = 3; receive(true)
                    }
                    Note("支持本地 YAML 或在网络页粘贴 HTTPS 订阅链接；导入不会自动连接。")
                }
            }, confirmButton = { TextButton(onClick = { receive(null) }) { Text("取消") } })
        BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Night,Color(0xff0d1d31))))
            .windowInsetsPadding(WindowInsets.safeDrawing),contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth >= 790.dp
            val small = maxWidth < 560.dp
            val spacing = if (small) 14.dp else 26.dp
            Column(Modifier.widthIn(max = 1180.dp).fillMaxWidth().padding(horizontal = spacing)) {
                Row(Modifier.padding(top = if (small) 16.dp else 21.dp,bottom = 15.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (fromConfig) IconButton(onClick = { host.finish() }) {
                        Icon(Icons.Rounded.ArrowBack,"返回配置",tint = Ice)
                    } else Icon(Icons.Rounded.Layers,null,tint = Sea,modifier = Modifier.size(30.dp))
                    Text("DroidDeck",color = Ice,fontSize = 23.sp,fontWeight = FontWeight.Bold)
                    Text("空间版",color = Sea,fontSize = 16.sp,fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    if (!small) {
                        Text(if (checked) "可用 ${facts.free} GiB" else "检测中",color = Dim,fontSize = 14.sp)
                        Box(Modifier.size(5.dp).background(if (facts.openXr) Sea else Hint,Block))
                        Text(if (facts.openXr) "OpenXR" else "检测运行时",color = Dim,fontSize = 14.sp)
                    }
                    Text(BuildConfig.VERSION_NAME,color = Dim,fontSize = 13.sp)
                }
                val tabs = listOf("开始" to Icons.Rounded.Home, "组件安装" to Icons.Rounded.Inventory2,
                    "空间与手柄" to Icons.Rounded.SportsEsports, "网络" to Icons.Rounded.Language)
                Row(Modifier.fillMaxWidth().clip(Pill).background(Color(0xff101f31)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    tabs.forEachIndexed { i,(name,image) ->
                        Row(Modifier.weight(if (small && i in 1..2) 1.55f else 1f).clip(Pill)
                            .background(if (tab == i) Color(0xff214359) else Color.Transparent)
                            .clickable(role = Role.Tab) { tab = i }.heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.Center,verticalAlignment = Alignment.CenterVertically) {
                            val ink = if (tab == i) Sea else Dim
                            if (!small) {
                                Icon(image,null,tint = ink,modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(name,color = ink,fontSize = if (small) 14.sp else 16.sp,fontWeight = FontWeight.Medium)
                        }
                    }
                }
                if (installing && tab != 1) {
                    Text(if (install.probing) "正在检测 Steam 下载线路" else "组件安装中，查看进度",
                        Modifier.fillMaxWidth().clickable { tab = 1 }.padding(10.dp),color = Sea)
                }
                key(tab) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 17.dp),
                        verticalArrangement = Arrangement.spacedBy(15.dp)) {
                        when (tab) {
                            0 -> StartPage(host,facts,wide,checked && !installing && !facts.stopping,revision,openBudget) { tab = it }
                            1 -> InstallPage(host,facts,install,other,wide,checked && !installing && !facts.running && !facts.stopping,revision,openBudget)
                            2 -> SpacePage(host,wide,!installing && !facts.running && !facts.stopping,revision)
                            3 -> NetworkPage(host,wide,revision)
                        }
                        Spacer(Modifier.height(5.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, icon: ImageVector, body: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(Block).background(Panel).border(1.dp,StrokeColor,Block)
        .padding(19.dp),verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon,null,tint = Sky,modifier = Modifier.size(23.dp))
            Text(title,color = Ice,fontSize = 19.sp,fontWeight = FontWeight.SemiBold)
        }
        body()
    }
}

@Composable
private fun Split(wide: Boolean, left: @Composable () -> Unit, right: @Composable () -> Unit) {
    if (wide) Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(15.dp)) {
        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(15.dp)) { left() }
        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(15.dp)) { right() }
    } else { left(); right() }
}

@Composable
private fun Note(value: String, ink: Color = Dim) {
    Text(value,color = ink,fontSize = 14.sp,lineHeight = 22.sp)
}

@Composable
private fun Launch(label: String, icon: ImageVector, main: Boolean = false,
                   enabled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, shape = Pill,
        modifier = modifier.heightIn(min = 50.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (main) Sea else Color(0xff243e56),
            contentColor = if (main) Night else Ice),
        contentPadding = PaddingValues(horizontal = 14.dp,vertical = 10.dp)) {
        Icon(icon,null,modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(8.dp))
        Text(label,fontSize = 16.sp,fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SwitchRow(label: String, detail: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(Pill).clickable(enabled = enabled,role = Role.Switch) { change(!on) }
        .padding(vertical = 3.dp),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label,color = if (enabled) Ice else Dim,fontSize = 16.sp,fontWeight = FontWeight.Medium)
            if (detail.isNotEmpty()) Note(detail)
        }
        Switch(checked = on,onCheckedChange = null,enabled = enabled)
    }
}

@Composable
private fun StateLine(label: String, state: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            null,tint = if (ok) Sea else Dim,modifier = Modifier.size(18.dp))
        Text(label,color = Ice,fontSize = 15.sp,modifier = Modifier.weight(1f))
        Note(state,if (ok) Sea else Dim)
    }
}

@Composable
private fun Components(f: DeviceFacts) {
    StateLine("Linux",if (f.linux) "已安装" else "待安装",f.linux)
    StateLine("通用 Proton · ARM64",if (f.arm != null) "已安装" else "待安装",f.arm != null)
    StateLine("VRChat · x86_64",when { f.scoped -> "已指定 11-14.8"; f.x64 -> "已安装"; else -> "可选" },f.scoped)
    StateLine("Steam 客户端",if (f.steam) "已安装" else "待安装",f.steam)
}

@Composable
private fun StartPage(host: PicoHubActivity, f: DeviceFacts, wide: Boolean, enabled: Boolean, revision: Int,
                      openBudget: (PicoBudgetMode) -> Unit, go: (Int) -> Unit) {
    val ready = f.ready && f.steam
    var endSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    if (f.stopping || f.running) Group("游戏会话", Icons.Rounded.PowerSettingsNew) {
        if (f.stopping) Note("正在退出游戏和 Steam，请稍等。", Hint)
        else {
            Note("关闭画面或回到普通窗口不会结束会话。要释放游戏占用的内存，请先保存进度，再结束会话。")
            Launch("结束游戏并退出", Icons.Rounded.PowerSettingsNew, modifier = Modifier.fillMaxWidth()) {
                endSessionId = SessionState.sessionId
            }
        }
    }
    endSessionId?.let { expectedId ->
        AlertDialog(onDismissRequest = { endSessionId = null }, title = { Text("结束游戏并退出？") },
            text = { Text("会退出当前游戏和 Steam。未保存的进度可能丢失。") },
            confirmButton = { TextButton(onClick = { endSessionId = null; host.endPicoSession(expectedId) }) { Text("结束会话") } },
            dismissButton = { TextButton(onClick = { endSessionId = null }) { Text("取消") } })
    }
    Box(Modifier.fillMaxWidth().clip(Block).background(Brush.horizontalGradient(listOf(
        Color(0xff173556), Color(0xff175175), Color(0xff14616a))))) {
        if (wide) Canvas(Modifier.matchParentSize()) {
            val mid = Offset(size.width * .81f,size.height * .5f)
            val w = minOf(size.width * .22f,size.height * .94f)
            val h = w * .58f
            rotate(-9f,mid) {
                for (i in 4 downTo 0) {
                    val pos = Offset(mid.x - w / 2 + w * i * .053f,mid.y - h / 2 - w * i * .024f)
                    drawRoundRect(if (i == 0) Color(0xff143853) else Sea.copy(alpha = .07f),
                        pos,Size(w,h),CornerRadius(w*.087f))
                    drawRoundRect(Sea.copy(alpha = if (i == 0) .9f else .4f),pos,Size(w,h),
                        CornerRadius(w*.087f),Stroke(w*.008f))
                }
                val triangle = androidx.compose.ui.graphics.Path().apply {
                    moveTo(mid.x-w*.055f,mid.y-h*.18f)
                    lineTo(mid.x+w*.09f,mid.y)
                    lineTo(mid.x-w*.055f,mid.y+h*.18f)
                    close()
                }
                drawPath(triangle,Sea)
            }
        }
        Column(Modifier.fillMaxWidth(if (wide) .64f else 1f).padding(23.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Note("PICO SPACE PRO    /    ARM64",Sea)
            Text(when { f.running -> "继续当前会话"; ready -> "启动 Steam"; else -> "准备游戏环境" },
                color = Ice,fontSize = 29.sp,fontWeight = FontWeight.Bold)
            Note(when {
                f.running -> "会话仍在运行。请先从 Steam 退出，再安装或替换组件。"
                ready -> "双手柄大屏支持 Steam 主页和游戏的立体显示。普通窗口适合登录、下载和多任务。"
                f.ready -> "还需要 Steam 客户端。可直接从 Valve 下载，完成后在普通窗口登录。"
                else -> "无需 Root。可联网安装 Linux、双版本 Proton 和 Steam，或直接导入 ZIP。完成后自动重新打开应用。"
            },Ice)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp),verticalAlignment = Alignment.CenterVertically) {
                Launch("双手柄大屏", Icons.Rounded.SportsEsports,
                    true,enabled && (ready || f.running),Modifier.weight(1.1f)) { host.openClient("cinema") }
                Launch("普通窗口", Icons.Rounded.DesktopWindows,
                    false,enabled && (ready || f.running),Modifier.weight(1f)) { host.openClient("steam") }
            }
            if (!ready && !f.running) {
                if (PicoFeatures.spacePro()) Note("已内置 PSP 手柄预设和 SteamVR 轻量输出，无需导入个人设置。", Sea)
                Launch("安装组件",Icons.Rounded.FolderOpen,true,enabled,Modifier.fillMaxWidth()) { go(1) }
            }
        }
    }
    if (PicoFeatures.spacePro() && PicoProcessBudget.supported) {
        Group("运行状态与子进程", Icons.Rounded.Speed) {
            f.headroom?.let {
                Note(it.description, if (it.issue == null) Sea else Hint)
                it.issue?.let { warning -> Note(warning, Hint) }
            }
            ProcessBudgetControls(host, enabled && !f.running && !f.stopping, revision, f.localPairing, openBudget, compact = true)
            TextButton(onClick = host::refreshFacts) { Text("重新检查") }
        }
    } else ChildProcessCard(host, f)
    Group("头显麦克风", Icons.Rounded.Mic) {
        val granted = PicoFeatures.granted(host, android.Manifest.permission.RECORD_AUDIO)
        val micEnabled = SessionPrefs.micEnabled(host)
        SwitchRow("启用头显麦克风", "使用 PICO 麦克风输入 Steam 和 VRChat；重新启动会话后生效。", granted && micEnabled,
            enabled = !f.running && !f.stopping) { host.setHeadsetMicrophone(it) }
        StateLine("系统录音权限", if (granted) "已授权" else "未授权", granted)
        if (!granted && SessionPrefs.micAsked(host)) {
            TextButton(onClick = host::appSettings) { Text("打开系统应用权限") }
        }
        Note(if (f.running) "请先结束游戏会话再修改。" else "游戏内选择 DirectAudioMic（实际麦克风）；不要选择 AAudioSink.monitor（播放声音监听）。")
    }
    Split(wide,{
        Group("游戏入口",Icons.Rounded.VideogameAsset) {
            Launch("游戏库与完整配置",Icons.Rounded.GridView,enabled = enabled,modifier = Modifier.fillMaxWidth()) { host.openClient("library") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Launch("SteamVR",Icons.Rounded.ViewInAr,enabled = enabled && ready && !f.running,modifier = Modifier.weight(1f)) {
                    host.openClient("steamvr")
                }
                Launch("VRChat",Icons.Rounded.Groups,enabled = enabled && ready && !f.running,modifier = Modifier.weight(1f)) {
                    host.openClient("vrc")
                }
            }
            Note("首次启动 SteamVR 会从 Valve 下载约 571 MB 的 ARM64 组件。先在 Steam 安装 VRChat，玩 VR 模式时请先进入 SteamVR，再在 Steam 里启动游戏并选择 VR 模式。")
        }
    },{
        Group("运行环境",Icons.Rounded.Inventory2) {
            Components(f)
            Launch("管理组件与更新",Icons.Rounded.Tune,modifier = Modifier.fillMaxWidth()) { go(1) }
        }
    })
    CommandDiagnosticsCard(host, f.agentCommands)
}

internal enum class PicoChildProcessAction { NONE, FIX, RESTORE }

internal fun picoChildProcessAction(status: PhantomProcessStatus?, running: Boolean): PicoChildProcessAction = when {
    running || status == null -> PicoChildProcessAction.NONE
    PhantomProcessLimit.blocksSteam(status) -> PicoChildProcessAction.FIX
    status == PhantomProcessStatus.DISABLED -> PicoChildProcessAction.RESTORE
    else -> PicoChildProcessAction.NONE
}

@Composable
private fun ChildProcessCard(host: PicoHubActivity, f: DeviceFacts) {
    var details by rememberSaveable { mutableStateOf(false) }
    val status = f.phantomStatus
    val action = picoChildProcessAction(status, f.running || f.stopping)
    Group("启动前检查 · 子进程", Icons.Rounded.CheckCircle) {
        StateLine("Android 子进程限制", when (status) {
            null -> "检查中…"
            PhantomProcessStatus.UNCOUNTED -> "原生模式，系统仍可能回收进程"
            PhantomProcessStatus.NOT_APPLICABLE -> "此系统无需调整"
            PhantomProcessStatus.DISABLED -> "系统限制已关闭"
            PhantomProcessStatus.ENABLED -> "限制开启"
            PhantomProcessStatus.UNSET -> "系统默认，未明确关闭"
            PhantomProcessStatus.UNREADABLE -> "暂时无法确认"
        }, status != null && !PhantomProcessLimit.blocksSteam(status))
        Note(when {
            status == null -> "正在读取设置；不会自动修改。"
            f.stopping -> "会话正在退出，请稍等。"
            f.running -> "会话正在运行。如需改系统设置，请先退出会话。"
            action == PicoChildProcessAction.FIX -> "当前启动方式需要系统明确关闭该限制。普通原生模式通常无需改；PRoot 诊断模式需要检查。"
            action == PicoChildProcessAction.RESTORE -> "当前可启动。若只是为排错临时关闭，结束 PRoot 调试并回到原生模式后可恢复系统限制。"
            status == PhantomProcessStatus.UNCOUNTED && PicoFeatures.spacePro() -> "保持系统原值即可。后台应用也会占用可用名额。"
            status == PhantomProcessStatus.UNCOUNTED -> "可以直接启动。如果 Steam 在游戏启动时退出，可先尝试「Steam Linux 精简」。"
            else -> "可以直接启动。"
        }, if (action == PicoChildProcessAction.FIX) Hint else Dim)
        if (action != PicoChildProcessAction.NONE) {
            val restore = action == PicoChildProcessAction.RESTORE
            Launch(when { details -> "收起步骤"; restore -> "查看如何恢复限制"; else -> "查看设置步骤" }, Icons.Rounded.Tune,
                main = !restore, modifier = Modifier.fillMaxWidth()) { details = !details }
            if (details) {
                Note(if (restore) "只在不用 PRoot 后恢复。命令会重新开启系统的子进程监控。"
                    else "关闭后会影响头显上的所有应用，可能允许更多后台子进程。只在当前模式确实需要时改。", Hint)
                Note(if (PhantomProcessLimit.hasDeveloperToggle())
                    if (restore) "1. 打开头显开发者选项，把「停止限制子进程」关掉（即恢复限制）。"
                    else "1. 打开头显开发者选项，把「停止限制子进程」打开（即关闭限制）。"
                else "1. 某些系统没有子进程开关；未找到时使用下面的电脑 ADB 方式。")
                Launch("打开头显开发者选项", Icons.Rounded.Settings, modifier = Modifier.fillMaxWidth()) {
                    host.openChildDeveloperSettings()
                }
                Note("2. 没有该选项时：在已用 ADB 连接头显的电脑终端运行下方命令。头显剪贴板不会自动同步到电脑，可按屏幕抄写。")
                val command = PhantomProcessLimit.adbCommand(enabled = restore)
                androidx.compose.foundation.text.selection.SelectionContainer { Note(command, Ice) }
                Launch("复制 ADB 命令（不执行）", Icons.Rounded.ContentCopy, modifier = Modifier.fillMaxWidth()) {
                    host.copyChildProcessCommand(restore)
                }
                Note("3. 返回此页会自动重查。一直留在此页的话，点击下方重查。")
            }
        }
        if (PicoProcessBudget.supported) {
            val budget by PicoProcessBudget.status.collectAsState()
            if (budget.message.isNotBlank()) Note(budget.message, if (budget.pending) Hint else Sea)
        }
        TextButton(onClick = host::refreshFacts) { Text("重新检查") }
    }
}

@Composable
private fun ProcessBudgetControls(host: PicoHubActivity, allowed: Boolean, revision: Int, paired: Boolean,
                                  openBudget: (PicoBudgetMode) -> Unit, compact: Boolean = false) {
    val state by PicoProcessBudget.status.collectAsState()
    val scope = rememberCoroutineScope()
    val appContext = host.applicationContext
    var busy by remember { mutableStateOf(false) }
    val title = when {
        state.pending -> "待恢复原值"
        state.active -> "本次已核验 64"
        state.mode == PicoBudgetMode.NEXT -> "下次 Steam 临时 64"
        state.mode == PicoBudgetMode.AUTO && !paired -> "自动 64 · 尚未配对"
        state.mode == PicoBudgetMode.AUTO && state.connectionIssue -> "自动 64 · 待连接"
        state.mode == PicoBudgetMode.AUTO -> "自动 64 · 启动时核验"
        else -> "沿用系统设置"
    }
    if (PicoFeatures.spacePro() && !compact) {
        SwitchRow("SteamVR 精简启动",
            "保留菜单、游戏声音和语音。暂停 Steam 视频采集、内置拼音和额外启动器调度，只用一个 Xwayland。完整退出 Steam 后再启动生效。",
            remember(host, revision) { PicoLinuxSlim.leanVrEnabled(host) }, enabled = allowed && !busy) { host.chooseSetting(PicoLinuxSlim.LEAN_VR, it) }
    }
    StateLine("子进程上限", title, !state.pending && !state.connectionIssue && (state.mode != PicoBudgetMode.AUTO || paired))
    if (state.message.isNotBlank()) Note(state.message, if (state.pending || state.connectionIssue) Hint else Dim)
    if (!compact && !state.active && state.reading != null) Note("上次读取的系统上限为 " + state.reading!!.effective)
    if (!allowed || busy || state.active) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (state.pending) {
        Launch("连接并恢复原值", Icons.Rounded.Undo, main = true, modifier = Modifier.fillMaxWidth()) { openBudget(state.mode) }
    } else {
        val options = buildList {
            if (PicoFeatures.spacePro()) add(PicoBudgetMode.AUTO.ordinal to "自动 64")
            add(PicoBudgetMode.SYSTEM.ordinal to "系统原值")
            add(PicoBudgetMode.NEXT.ordinal to "仅下次 64")
        }
        Choices("保持 Android 进程监控，结束 Steam 会话时恢复原值", options, state.mode.ordinal) { choice ->
            val requested = PicoBudgetMode.entries[choice]
            if (requested != PicoBudgetMode.SYSTEM) openBudget(requested)
            else scope.launch {
                busy = true
                try { withContext(Dispatchers.IO) { PicoProcessBudget.select(appContext, PicoBudgetMode.SYSTEM) } }
                catch (_: Exception) { host.notifyUser("未能保存上限偏好，请重试。") }
                finally { busy = false }
            }
        }
        if (state.mode == PicoBudgetMode.AUTO) {
            Note(if (paired) "每次启动 Steam 时核验。连接失败、内存不足或严重发热时保留系统值。"
                else "无线调试打开后，还需在 DD 内配对一次。未配对时照常启动，沿用系统值。")
            TextButton(onClick = { openBudget(PicoBudgetMode.AUTO) }) {
                Text(if (paired) "检查配对与端口" else "配对这台头显")
            }
        }
    }
}

@Composable
private fun ProcessBudgetDialog(host: PicoHubActivity, revision: Int, requested: PicoBudgetMode,
                                paired: Boolean, dismiss: () -> Unit) {
    val app = host.applicationContext
    val scope = rememberCoroutineScope()
    val restoring = remember { PicoProcessBudget.status.value.pending }
    var hasPairing by remember { mutableStateOf(paired) }
    var pair by remember { mutableStateOf(!paired) }
    var connect by remember { mutableStateOf("") }
    var pairing by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var desktop by remember { mutableStateOf(false) }
    var radio by remember { mutableStateOf<PicoWirelessSetup.State?>(null) }
    var busy by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val port = PicoWirelessSetup.validPort(connect)
    val pairPort = PicoWirelessSetup.validPort(pairing)
    val spacePro = PicoFeatures.spacePro()
    val valid = PicoWirelessSetup.validEntry(connect, pairing, code, pair, hasPairing)
    val scroll = rememberScrollState()
    LaunchedEffect(notice) { if (notice.isNotBlank()) scroll.scrollTo(0) }
    fun validInput(s: String, length: Int) = s.length <= length && s.all { it in '0'..'9' }
    fun verify() {
        if (busy || !valid) return
        val secret = code
        val needsPairing = pair
        code = ""
        busy = true
        consent = false
        notice = ""
        scope.launch {
            try {
                if (SessionState.running || SessionState.phase == SessionPhase.STOPPING ||
                    PicoPackages.progress.value.running || Onboarding.active.value.isNotEmpty()) {
                    notice = "请在安装和 Steam 会话都结束后重试。"
                    return@launch
                }
                if (needsPairing) {
                    val saved = withContext(Dispatchers.IO) { PicoWirelessSetup.pair(app, port, pairPort, secret) }
                    if (!saved) {
                        notice = "未找到本机配对端口。请保持配对窗口打开，填写弹窗里的端口和六位码。"
                        return@launch
                    }
                    hasPairing = true
                    pair = false
                    pairing = ""
                }
                val result = withContext(Dispatchers.IO) {
                    if (restoring) PicoProcessBudget.retryRecovery(app, port)
                    else PicoProcessBudget.select(app, requested, port)
                    PicoProcessBudget.status.value
                }
                if (result.connectionIssue || result.pending || (!restoring && result.reading == null)) {
                    notice = if (result.connectionIssue && hasPairing)
                        "配对记录已保存。请填无线调试主页的连接端口，再点核验，无需再输配对码。若已在系统中取消配对，请重新配对。"
                    else result.message.ifBlank { "本次未能核验，请稍后重试。" }
                } else dismiss()
            } catch (_: Exception) {
                notice = if (needsPairing && pair) "配对未完成。请检查配对端口与六位码，其他设备的配对会保留。"
                    else "未能核验连接，请检查无线调试主页的端口。"
            } finally {
                busy = false
                host.refreshFacts()
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        containerColor = Panel, titleContentColor = Ice,
        title = { Text(when {
            restoring -> "恢复原来的子进程上限"
            requested == PicoBudgetMode.AUTO -> "本机配对与自动 64"
            else -> "下次临时使用 64"
        }) },
        text = {
            val focused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(revision, spacePro, focused, refresh) {
                if (spacePro && !busy && focused) {
                    consent = false
                    radio = withContext(Dispatchers.IO) { PicoWirelessSetup.read(app) }
                }
            }
            Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (notice.isNotBlank()) Note(notice, Hint)
                if (desktop) {
                    Note("用已授权的 USB 电脑，在已配置 DroidDeck 控制工具的源码目录执行以下命令。启动游戏后保持 USB 连接和终端开启。", Ice)
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Note("python tools/pico/process_budget.py next-session", Sea)
                    }
                    Note("USB 工具只能恢复这台电脑保存的原值。DD 本机配对的改动请用 DD 恢复。")
                } else {
                    if (spacePro) {
                        StateLine("头显无线调试", radio?.title ?: "检查中…", radio == PicoWirelessSetup.State.ON)
                        when (radio) {
                            PicoWirelessSetup.State.OFF -> {
                                if (consent) {
                                    Note("已授权的调试设备可通过当前 Wi-Fi 连接。只在自己的可信网络上开启。", Hint)
                                    Launch("确认网络可信并开启", Icons.Rounded.Wifi, main = true, enabled = !busy) {
                                        consent = false
                                        busy = true
                                        notice = ""
                                        scope.launch {
                                            try {
                                                radio = withContext(Dispatchers.IO) { PicoWirelessSetup.enableAfterConfirmation(app) }
                                                if (radio != PicoWirelessSetup.State.ON)
                                                    notice = "系统未保持开启，请检查 Wi-Fi 授权。"
                                            } finally { busy = false }
                                        }
                                    }
                                } else Launch("开启无线调试", Icons.Rounded.Wifi, enabled = !busy) { consent = true }
                            }
                            PicoWirelessSetup.State.NO_DEVELOPER -> Note("请先在头显里打开开发者选项。", Hint)
                            PicoWirelessSetup.State.NO_WIFI -> Note("请先连接可信 Wi-Fi。", Hint)
                            PicoWirelessSetup.State.NO_PERMISSION -> {
                                Note("请在开发者选项里开启。已授权独立开关时也可用它开启。")
                                TextButton(enabled = !busy, onClick = host::openWirelessSwitch) { Text("使用独立开关") }
                            }
                            else -> Unit
                        }
                    }
                    if (pair) Note("点「无线调试」文字，记下主页连接端口。再点「使用配对码配对设备」，保持弹窗打开，回到 DD 输入六位码。")
                    else Note("使用本机保存的配对。连接端口在无线调试主页的 IP 地址末尾，重开无线调试后可能变化。")
                    Row {
                        TextButton(enabled = !busy, onClick = { host.openChildDeveloperSettings(wireless = true) }) { Text("打开开发者选项") }
                        if (spacePro) TextButton(enabled = !busy, onClick = { notice = ""; refresh++ }) { Text("刷新状态") }
                    }
                    OutlinedTextField(connect, { if (validInput(it,5)) connect = it },
                        modifier = Modifier.fillMaxWidth().testTag("pico-adb-connect"), enabled = !busy,
                        label = { Text("连接端口（可自动查找）") }, singleLine = true,
                        isError = connect.isNotBlank() && port == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (spacePro && radio == PicoWirelessSetup.State.ON && connect.isBlank()) {
                        TextButton(enabled = !busy, onClick = {
                            busy = true
                            notice = ""
                            scope.launch {
                                try {
                                    val found = withContext(Dispatchers.IO) { PicoWirelessSetup.findConnectionPort(app) }
                                    if (found == null) notice = "系统未公布连接端口，请填写无线调试主页的端口。"
                                    else connect = found.toString()
                                } finally { busy = false }
                            }
                        }) { Text("查找本机连接端口") }
                    }
                    if (pair) {
                        OutlinedTextField(pairing, { if (validInput(it,5)) pairing = it },
                            label = { Text("配对端口（可自动查找）") }, singleLine = true,
                            isError = pairing.isNotEmpty() && (pairPort == null || pairPort == port),
                            modifier = Modifier.fillMaxWidth(), enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        if (port != null && pairPort == port) Note("两个端口不同，配对端口在配对弹窗里。", Hint)
                        OutlinedTextField(code, { if (validInput(it,6)) code = it }, label = { Text("六位配对码") },
                            modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                        Note("两个端口可先留空。配对码只在本机使用。")
                    }
                    if (hasPairing) TextButton(enabled = !busy, onClick = {
                        pair = !pair; pairing = ""; code = ""; notice = ""
                    }) { Text(if (pair) "使用已有配对" else "重新配对") }
                }
                Note("临时上限影响整台头显，可能增加内存占用和耗电。保持进程监控，退出 Steam 后恢复。断连或异常退出后请回来确认。", Hint)
                if (!restoring && requested == PicoBudgetMode.NEXT) TextButton(enabled = !busy, onClick = {
                    desktop = !desktop; code = ""; pairing = ""; pair = !hasPairing; notice = ""; consent = false
                }) { Text(if (desktop) "改用本机配对" else "用 USB 电脑临时调整") }
            }
        },
        confirmButton = {
            if (desktop) TextButton(onClick = dismiss) { Text("知道了") }
            else TextButton(enabled = !busy && valid, onClick = ::verify) {
                Text(if (restoring) "恢复并核验" else if (pair) "本机配对并核验" else "核验并选择")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("取消") } },
    )
}

@Composable
private fun CommandDiagnosticsCard(host: PicoHubActivity, enabled: Boolean) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    Group("开发者诊断", Icons.Rounded.Terminal) {
        StateLine("droiddeckctl", if (enabled) "已授权" else "未授权", enabled)
        Note("只在排查 VRChat 等问题时按需开启，与头显开发者模式、USB 调试和启动正常游戏无关。")
        TextButton(onClick = { if (enabled) host.setDiagnosticCommands(false) else confirm = true }) {
            Text(if (enabled) "关闭命令行诊断" else "授权命令行诊断…")
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("允许 droiddeckctl？") },
        text = { Text("已授权的 ADB 调试端可控制 DroidDeck 会话、执行会话内命令、发送输入及读取日志。此权限会保持开启，排查完可在这里关闭。") },
        confirmButton = { TextButton(onClick = { confirm = false; host.setDiagnosticCommands(true) }) { Text("允许") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}

@Composable
private fun InstallPage(host: PicoHubActivity, f: DeviceFacts, p: PicoPackages.Progress,
                        jobs: Map<Onboarding.Step,Onboarding.Progress>, wide: Boolean, allowed: Boolean, revision: Int,
                        openBudget: (PicoBudgetMode) -> Unit) {
    val failures by Onboarding.failed.collectAsState()
    val step = jobs.values.firstOrNull()
    if (p.stage.isNotEmpty() || step != null || failures[Onboarding.Step.STEAM] != null || f.running) {
        Group(if (p.probing) "线路检测" else if (p.running || step != null) "正在安装" else "安装状态",Icons.Rounded.Info) {
            val percent = step?.percent ?: p.percent
            val msg = when {
                f.running -> "请先退出当前游戏会话，保留已有数据后再安装。"
                step != null -> step.label
                p.stage.isNotEmpty() -> p.stage
                else -> "Steam 下载未完成，可重新下载或选择个人离线包。"
            }
            Note(msg, if (p.failed) Hint else Ice)
            val active by com.droiddeck.launcher.session.SteamClientPrefetch.route.collectAsState()
            val transfer by com.droiddeck.launcher.session.SteamClientPrefetch.transfer.collectAsState()
            if (active != null && (p.running || step != null)) Note("最近使用的线路 · $active", Sea)
            if (transfer != null && (p.running || step != null)) Note(transfer.orEmpty(), Ice)
            if (step != null || p.running) {
                if (percent < 0) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                else {
                    LinearProgressIndicator(progress = { percent.coerceIn(0,100)/100f }, modifier = Modifier.fillMaxWidth())
                    Note("$percent%")
                }
            }
        }
    }
    Split(wide,{
        Group("自主导入",Icons.Rounded.FolderOpen) {
            Note("无需解压。选择网盘下载的 ZIP，或从文件管理器分享到此应用。也可多选 .tar.zst 和 .tar.gz。校验安装成功后自动重新打开应用。")
            if (!f.ready) Note("首次联网安装建议预留 12 GiB。导入四合一包时，建议 ZIP 下载后仍有 14 GiB 空间。SteamVR 和游戏另计。")
            Launch("选择本地安装包",Icons.Rounded.FileOpen,true,allowed,Modifier.fillMaxWidth()) { host.pick() }
            Launch("扫描下载目录和应用目录",Icons.Rounded.Search,enabled = allowed,modifier = Modifier.fillMaxWidth()) {
                PicoPackages.scan(host)
            }
            Note("扫描时请保留原文件名。应用专用目录为 Android/data/${host.packageName}/files/pico-import。")
            if (!f.storage) {
                TextButton(onClick = { host.storageSettings() }) { Text("下载目录不可见时，查看文件访问权限") }
            }
        }
        Group("联网安装",Icons.Rounded.CloudDownload) {
            Note("仅下载缺少的组件。Linux 和两种 Proton 来自 DroidDeck，合计约 1.54 GB。Steam 客户端由 Valve 提供，安装后用自己的账号登录。")
            if (PicoFeatures.spacePro()) {
                val route = remember(revision) { PicoSteamRoute.choice(host) }
                Choices("Steam 客户端下载线路", PicoSteamRoute.choices, route, enabled = allowed) {
                    host.updateSettings(mapOf(PicoSteamRoute.KEY to it))
                }
                Note("自动择优会在本机比较三条官方线路。手动选择时优先尝试指定线路，遇到故障可换线续传。仅用于空间版下载客户端，离线导入不测速，Steam 游戏下载地区保持原设置。")
                val result by PicoSteamRoute.result.collectAsState()
                Launch(if (p.probing) "检测中…" else "检测下载线路", Icons.Rounded.Speed,
                    enabled = allowed && f.linux, modifier = Modifier.fillMaxWidth()) {
                    PicoPackages.measureClientRoutes(host)
                }
                if (result != null) Note(result.orEmpty(), Sea)
                Note(if (f.linux) "每条线路取样 256 KiB。结果仅供参考，测速会保留你的线路选择。"
                    else "安装 Linux 后即可检测三条线路的下载速度。")
            }
            if (!f.ready || !f.x64 || !f.steam) {
                Launch("一键补齐组件和 Steam", Icons.Rounded.Download, true, allowed, Modifier.fillMaxWidth()) {
                    PicoPackages.repair(host, withVrChat = true, includeSteam = true)
                }
            }
            Launch("补齐 Linux 和双版本 Proton",Icons.Rounded.Download,enabled = allowed,modifier = Modifier.fillMaxWidth()) {
                PicoPackages.repair(host,withVrChat = true)
            }
            Launch(if (f.steam) "Steam 已就绪" else "下载 Steam 客户端",Icons.Rounded.Download,
                enabled = allowed && f.linux && !f.steam,modifier = Modifier.fillMaxWidth()) { host.getSteam() }
        }
    },{
        Group("已安装组件",Icons.Rounded.Inventory2) {
            Components(f)
            GameCompatibilityButton(host, allowed && f.steam && f.linux)
            Note("可用空间 ${f.free} GiB。四合一包仅供本人使用，首次登录和必要更新仍需联网。")
            if (f.scoped) Launch("恢复 VRChat 原有设置",Icons.Rounded.Undo,enabled = allowed) { host.restore() }
        }
        Group("更新偏好",Icons.Rounded.Settings) {
            SwitchRow("自动更新","控制 DroidDeck 和运行组件的后台更新。默认关闭。",
                PicoFeatures.automaticUpdates(host),allowed) { host.updates(it) }
            Note("手动导入的 Proton 版本单独保留。Steam 客户端和游戏由 Valve 管理，联网时仍可能要求升级。")
        }
        if (PicoProcessBudget.supported) Group("子进程与稳定性", Icons.Rounded.Tune) {
            ProcessBudgetControls(host, allowed, revision, f.localPairing, openBudget)
        }
    })
}

@Composable
private fun Choices(label: String, options: List<Pair<Int,String>>, value: Int, enabled: Boolean = true, selected: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Note(label)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            options.forEach { (option,caption) ->
                val current = value == option
                Box(Modifier.clip(Pill).background(if (current) Sea else Color(0xff243e56))
                    .selectable(current, enabled = enabled, role = Role.RadioButton) { selected(option) }.heightIn(min = 46.dp).widthIn(min = 46.dp)
                    .padding(horizontal = 12.dp),contentAlignment = Alignment.Center) {
                    Text(caption,color = if (current) Night else Ice,fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun SpacePage(host: PicoHubActivity, wide: Boolean, allowed: Boolean, revision: Int) {
    val prefs = remember(host,revision) { PicoFeatures.prefs(host) }
    val probe by PicoFeatures.lastTest.collectAsState()
    val useXbox = SessionPrefs.steamController(host) == SessionPrefs.CONTROLLER_XBOX360
    @Composable fun setting(key: String, label: String, help: String, permission: String? = null, default: Boolean = false) {
        val checked = prefs.getBoolean(key,default) && (permission == null || PicoFeatures.available(host,permission))
        SwitchRow(label,help,checked) { host.chooseSetting(key,it,permission) }
    }
    Split(wide,{
        Group("大屏画面",Icons.Rounded.DesktopWindows) {
            setting("stereo","2D 转 3D","使用本机深度估计。边缘可能有重影，感觉不适时可随时关闭。")
            if (prefs.getBoolean("stereo",false)) {
                Choices("立体强度",(1..6).map { it to it.toString() },prefs.getInt("depth",3)) {
                    host.updateSettings(mapOf("depth" to it))
                }
                Choices("零视差平面",listOf(30 to "30%",50 to "50%",70 to "70%"),prefs.getInt("plane",50)) {
                    host.updateSettings(mapOf("plane" to it))
                }
            }
            setting("wideFocus","大屏注视清晰区","只作用于头显合成，不改变游戏渲染。开启后周边降低清晰度；关闭或失去眼动时保留全屏清晰。",PicoFeatures.EYES)
            if (prefs.getBoolean("wideFocus",false)) {
                Choices("清晰区宽度",listOf(60 to "60%",72 to "72%",82 to "82%"),prefs.getInt("radius",72)) {
                    host.updateSettings(mapOf("radius" to it))
                }
            }
            Note("进入大屏后也可用下方控制面板实时调整。")
        }
        Group("双手柄与补键",Icons.Rounded.SportsEsports) {
            StateLine("虚拟手柄",if (useXbox) "Xbox 360" else "其他模式",useXbox)
            if (!useXbox) Launch("切换为 Xbox 360",Icons.Rounded.SportsEsports,true,allowed) { host.xbox() }
            Note("左右摇杆及按压对应 LS / RS 和 L3 / R3。扳机对应 LT / RT，侧握对应 LB / RB，X、Y、A、B 保持原位。")
            Note("在双手柄大屏内用左摇杆或方向键选择，A 确认、B 返回。游戏获得焦点时自动切回 Xbox。可在下方面板切换模式。")
            Note("普通窗口使用系统指针。顶部可打开补键，或直接切到双手柄大屏。")
            Launch("打开手柄自检",Icons.Rounded.Gamepad,enabled = allowed,modifier = Modifier.fillMaxWidth()) { host.test(false) }
        }
    },{
        if (PicoFeatures.headset()) PicoControllerAlignmentCard(host, allowed, revision)
        Group("SteamVR 与 VRChat",Icons.Rounded.ViewInAr) {
            if (PicoFeatures.headset()) {
                Choices("VRChat 游戏渲染比例", listOf(
                    0 to "跟随 SteamVR", 75 to "75%", 60 to "60%", 45 to "45%"
                ), PicoVrChatPerformance.requested(host)) {
                    host.updateSettings(mapOf(PicoVrChatPerformance.KEY to it))
                }
                Note("比例越低，游戏请求绘制的像素越少，远处文字也可能变模糊。仅对 VRChat 生效，重启 SteamVR 后应用。")
                setting(PicoVrChatPerformance.MONITOR, "显示 VRChat 提交帧率",
                    "开启后在本机统计游戏提交的新帧和耗时，重新进入 SteamVR 生效。关闭后不启动统计进程。", default = PicoVrChatPerformance.DEFAULT_MONITOR)
                if (prefs.getBoolean(PicoVrChatPerformance.MONITOR,PicoVrChatPerformance.DEFAULT_MONITOR)) {
                    val recent by PicoVrChatPerformance.last.collectAsState()
                    val data = recent
                    fun value(n: Double?, unit: String) = n?.let { "%.1f".format(java.util.Locale.ROOT,it) + unit } ?: "暂无数据"
                    StateLine("游戏提交帧率",value(data?.submits, " FPS"), data?.submits != null)
                    if (data != null && data.submits == null && data.shown != null) {
                        StateLine("SteamVR 已呈现帧记录", value(data.shown, " 帧/秒"), true)
                        Note("SteamVR 未提供有效提交计数。每个已呈现的帧编号只计一次，画面可能经过重投影。")
                    }
                    if (data != null) {
                        Note("连续采样 ${value(data.seconds," 秒")}  ·  提交前场景 GPU ${value(data.gpu," ms")}")
                        Note("应用 GPU ${value(data.appGpu," ms")}  ·  应用 CPU ${value(data.cpu," ms")}")
                        if (data.timeouts != null && data.timeoutPresents != null) {
                            Note("SteamVR 超时 ${data.timeouts} 次，期间呈现 ${data.timeoutPresents} 次。采样时长包含超时等待。")
                        }
                    }
                }
            }
            if (PicoFeatures.headset()) setting("steamVrEye","将视线共享给 SteamVR（实验）","仅向支持的 SteamVR 应用提供眼动输入；与注视分区、OSC 独立，不提高帧率。需要系统眼动权限，重新进入 SteamVR 生效。",PicoFeatures.EYES)
            setting("vrFocus","SteamVR 注视清晰区（头显合成）","只在头显合成时降低外圈清晰度，不降低 VRChat 等游戏自身的渲染负载。眼动无效时恢复全画面。",PicoFeatures.EYES)
            if (PicoFeatures.headset()) {
                val lightOutput = PicoFeatures.spacePro()
                Choices("SteamVR 每眼游戏渲染建议", listOfNotNull(
                    PicoSteamVrRenderTarget.REDUCED to "1920×1800",
                    PicoSteamVrRenderTarget.PERFORMANCE to "1600×1500（性能）",
                    PicoSteamVrRenderTarget.LOW to "1280×1200（低负载）",
                    if (lightOutput) PicoSteamVrRenderTarget.LIGHT to "1280×1200 + 轻量输出" else null,
                    PicoSteamVrRenderTarget.NATIVE to "原生建议"
                ), PicoSteamVrRenderTarget.requested(host)) {
                    host.updateSettings(mapOf(PicoSteamVrRenderTarget.KEY to it))
                }
                Note("下次启动 SteamVR 生效。部分游戏会自行选择分辨率。低负载档可减少游戏渲染的像素，画面会稍模糊，头显视野不变。")
                if (lightOutput) Note("Space Pro 默认使用轻量输出，VRChat 默认 45%。轻量输出将每眼输出宽高减半，本次 SteamVR 全局比例暂设为 100%，退出后恢复。想看清小字可选更高分辨率或提高 VRChat 比例。")
                Choices("SteamVR 头显刷新率", listOf(0 to "系统默认", 72 to "72 Hz", 90 to "90 Hz"),
                    PicoSteamVrRefreshRate.clean(prefs.getInt(PicoSteamVrRefreshRate.KEY, PicoSteamVrRefreshRate.defaultValue))) {
                    host.updateSettings(mapOf(PicoSteamVrRefreshRate.KEY to it))
                }
                Note("只请求头显运行时支持的刷新档，重新进入 SteamVR 生效；不支持时保持实际当前档。")
                Choices("VRChat（仅 VR 模式）帧率上限", listOf(0 to "默认", 36 to "36 FPS", 45 to "45 FPS"),
                    PicoVrChatFps.clean(prefs.getInt(PicoVrChatFps.KEY, PicoVrChatFps.defaultValue))) {
                    host.updateSettings(mapOf(PicoVrChatFps.KEY to it))
                }
                Note("仅 SteamVR 已启动且未选择 --no-vr 时添加 VRChat 官方帧率上限；下一次启动 Steam 生效。不覆盖其他自定义启动参数。")
                if (prefs.getBoolean("vrFocus", false)) {
                    Choices("SteamVR 注视清晰区", listOf(
                        PicoSteamVrRenderTarget.FOCUS_REFERENCE to "均衡 33×31%",
                        PicoSteamVrRenderTarget.FOCUS_SLIM to "偏窄 29×33%",
                        PicoSteamVrRenderTarget.FOCUS_WIDE to "宽 50×50%"
                    ), PicoSteamVrRenderTarget.focusRange(prefs.getInt(PicoSteamVrRenderTarget.FOCUS_RANGE_KEY,
                        PicoSteamVrRenderTarget.FOCUS_REFERENCE))) {
                        host.updateSettings(mapOf(PicoSteamVrRenderTarget.FOCUS_RANGE_KEY to it))
                    }
                    Note("按每眼投影宽×高计算，前两档参考 PimaxXR / Varjo 的公开设置。重新进入沉浸模式后生效。")
                    Choices("SteamVR 注视点外围分辨率", listOf(2 to "1/2", 3 to "1/3（默认）", 4 to "1/4"),
                        PicoSteamVrRenderTarget.peripheral(prefs.getInt(PicoSteamVrRenderTarget.PERIPHERY_KEY,
                            PicoSteamVrRenderTarget.PERIPHERY_DEFAULT))) {
                        host.updateSettings(mapOf(PicoSteamVrRenderTarget.PERIPHERY_KEY to it))
                    }
                    Note("仅降低头显合成中的外围采样尺寸，不降低游戏渲染分辨率；丢失有效眼动时自动显示全画面。")
                }
            }
            setting("opticalHands","手势和手指骨骼","将有效关节交给本机 SteamVR。开启系统手部追踪，放下手柄后抬起双手。",PicoFeatures.HANDS)
            HorizontalDivider(color = StrokeColor)
            Note("以下功能只向本机 VRChat 的 OSC 端口发送数据。请在 VRChat 操作菜单开启 OSC。",Sky)
            setting("eyeOsc","视线方向","驱动虚拟形象的眼睛。",PicoFeatures.EYES)
            setting("faceOsc","面部捕捉","使用头显表情数据，需兼容的虚拟形象。",PicoFeatures.FACE)
            setting(PicoFeatures.LEGACY_ENABLED_KEY,"旧版 VRCFaceTracking v2","仅发送你指定的模型参数，不发送原生面追包。")
            if (prefs.getBoolean(PicoFeatures.LEGACY_ENABLED_KEY,false)) {
                var legacyNames by rememberSaveable {
                    mutableStateOf(prefs.getString(PicoFeatures.LEGACY_NAMES_KEY,"").orEmpty())
                }
                var legacySaved by rememberSaveable { mutableStateOf(false) }
                OutlinedTextField(value = legacyNames, onValueChange = {
                    legacyNames = it.take(4096)
                    legacySaved = false
                }, label = { Text("模型的 v2 参数（每行一个）") },
                    placeholder = { Text("FT/v2/JawOpen") }, modifier = Modifier.fillMaxWidth(), maxLines = 5)
                TextButton(onClick = {
                    prefs.edit().putString(PicoFeatures.LEGACY_NAMES_KEY,legacyNames).apply()
                    legacySaved = true
                }) { Text(if (legacySaved) "已保存，重新进入 VR 生效" else "保存模型参数") }
                Note("从模型 OSC 配置复制确切输入地址。Float 直接填；Bool 地址加 Bool: 前缀，并填齐该参数组的所有位。仅支持已列出的 v2 表达，不支持 v1 或 Int。")
            }
            setting("bodyOsc","腿环与全身追踪","先在系统配对并校准腿环，再到 VRChat 校准全身追踪。")
            if (prefs.getBoolean("bodyOsc",false)) setting("extraJoints","额外关节","有有效数据时加入双膝、胸部和双肘。")
            Note("更改后请重新进入对应的空间模式。")
        }
        Group("Steam Linux 精简（实验）",Icons.Rounded.Settings) {
            SwitchRow("息屏后保留 Steam 5 分钟",
                "后台行为选「原生」时，短暂摘下头显可继续启动游戏。头显仍会息屏，期间耗电可能增加。手动暂停始终生效。",
                prefs.getBoolean(PicoScreenGrace.KEY,true)) { host.chooseSetting(PicoScreenGrace.KEY,it) }
            if (PicoLinuxSlim.leanVrEnabled(host)) Note("精简启动已为 SteamVR 和 VRChat 直接启动启用下两项。这里可为其他 Steam 会话单独设置。")
            setting(PicoLinuxSlim.ONE_XWAYLAND,"使用单个 Xwayland",
                "少开一个 X11 显示进程。若 Steam 界面、游戏窗口或焦点异常，请关闭后重开会话。")
            setting(PicoLinuxSlim.DISABLE_CAPTURE,"关闭 Steam 视频采集",
                "不启动录屏和远程畅玩的画面采集；不修改游戏声音或语音。需要 Steam 录制或远程畅玩时请保持关闭。")
            setting(PicoLinuxSlim.HIDE_VR_DASHBOARD,"隐藏 SteamVR 仪表板",
                "默认保留 SteamVR 菜单。开启后尝试阻止仪表板自动打开，网页进程仍可能运行。")
            Note("更改后请重启 Steam。PICO 默认在游戏退出后保留 Steam，可在会话选项中更改。")
        }
        Group("追踪自检",Icons.Rounded.Sensors) {
            Note("只在头显检查有效帧，不保存关节值，不发送 OSC。请按提示授予所需权限。")
            Launch("开始本机自检",Icons.Rounded.PlayArrow,true,allowed,Modifier.fillMaxWidth()) { host.test(true) }
            probe?.let { test ->
                StateLine("双手柄",if (test.hands == 3) "已识别" else "尚未同时识别",test.hands == 3)
                StateLine("立体深度",if (test.depth) "已生成" else "未检测到",test.depth)
                listOf(2 to "视线",4 to "表情",8 to "腰和双脚",64 to "左手关节",128 to "右手关节",
                    256 to "捏合",512 to "握拳").forEach { (bit,label) ->
                    val ok = test.live and bit != 0
                    StateLine(label,when { ok -> "已检测"; test.ready and bit != 0 -> "等待有效帧"; else -> "未启用或不支持" },ok)
                }
            }
            TextButton(onClick = { host.appSettings() }) { Text("查看系统权限") }
        }
    })
}

@Composable
private fun PicoControllerAlignmentCard(host: PicoHubActivity, allowed: Boolean, revision: Int) {
    val setting = remember(host, revision) { PicoControllerAlignment.read(host) }
    var show by rememberSaveable { mutableStateOf(false) }
    Group("SteamVR · 手柄对齐", Icons.Rounded.Gamepad) {
        val preset = PicoControllerAlignment.psp
        StateLine("握持位置", when {
            !setting.enabled -> "无额外偏移"
            setting == preset -> "PSP 预设已启用"
            else -> "自定义"
        }, setting.enabled)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(selected = !setting.enabled, onClick = {
                if (setting.enabled) host.saveControllerAlignment(setting.copy(enabled = false))
            }, label = { Text("原始握持点") }, enabled = allowed)
            FilterChip(selected = setting == preset, onClick = {
                if (setting != preset) host.saveControllerAlignment(preset)
            }, label = { Text("PSP 预设") }, enabled = allowed)
        }
        Note("PICO Space Pro 首次使用默认启用 PSP 预设。左右手各向内 17 mm、向下 21 mm、向前 45 mm，俯仰 −6°。选中后自动保存。")
        Note("SteamVR 使用 Quest 手柄模型。双摇杆同时按住约 1 秒，随时打开校准面板。指向按钮扣扳机即可微调，A 保存，B 取消。")
        Launch("进入 SteamVR 实时校准", Icons.Rounded.Gamepad, enabled = allowed, modifier = Modifier.fillMaxWidth()) {
            host.openClient("steamvr", calibrate = true)
        }
        Launch("手动填写偏移", Icons.Rounded.Tune, enabled = allowed, modifier = Modifier.fillMaxWidth()) { show = true }
        if (!allowed) Note("当前会话中可直接在 SteamVR 里长按双摇杆打开校准面板。")
    }
    if (show && allowed) {
        var draft by remember(setting) { mutableStateOf(setting) }
        var right by remember { mutableStateOf(false) }
        val values = if (right) draft.right else draft.left
        AlertDialog(onDismissRequest = { show = false }, title = { Text("手柄对齐（实验）") }, text = {
            Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SwitchRow("开启手动补偿", "仅物理手柄；光学手部追踪不应用。", draft.enabled) { draft = draft.copy(enabled = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(selected = !right, onClick = { right = false }, label = { Text("左手") })
                    FilterChip(selected = right, onClick = { right = true }, label = { Text("右手") })
                }
                Note("每次只调一轴，先试 5 mm 或 5°。按手柄本地轴：+X 向右，+Y 向上，−Z 向前。保存后下次进入 SteamVR 生效。")
                val labels = listOf("左右 X", "上下 Y", "前后 Z", "绕 X", "绕 Y", "绕 Z")
                labels.forEachIndexed { axis, label ->
                    val limits = PicoControllerAlignment.range(axis)
                    val suffix = if (axis < 3) " mm" else "°"
                    fun update(next: Int) {
                        val updated = values.toMutableList().also { it[axis] = PicoControllerAlignment.limit(axis, next) }
                        draft = if (right) draft.copy(right = updated) else draft.copy(left = updated)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$label：${values[axis]}$suffix", modifier = Modifier.weight(1f))
                        TextButton(enabled = draft.enabled && values[axis] > limits.first,
                            onClick = { update(values[axis] - 1) }) { Text("−1") }
                        TextButton(enabled = draft.enabled && values[axis] < limits.last,
                            onClick = { update(values[axis] + 1) }) { Text("+1") }
                    }
                    Slider(value = values[axis].toFloat(), onValueChange = { update(kotlin.math.round(it).toInt()) },
                        valueRange = limits.first.toFloat()..limits.last.toFloat(), enabled = draft.enabled)
                }
                TextButton(onClick = { draft = PicoControllerAlignment.Setting() }) { Text("左右归零并关闭补偿") }
            }
        }, confirmButton = { TextButton(onClick = { host.saveControllerAlignment(draft); show = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { show = false }) { Text("取消") } })
    }
}

@Composable
private fun NetworkPage(host: PicoHubActivity, wide: Boolean, revision: Int) {
    val state by PicoClash.status.collectAsState()
    val clash by PicoClash.overview.collectAsState()
    var network by remember { mutableStateOf(PicoNetwork.Local()) }
    var refresh by remember { mutableIntStateOf(0) }
    var reveal by remember { mutableStateOf(false) }
    val uu = remember(revision) { PicoNetwork.installed(host,PicoNetwork.UU) }
    val box = remember(revision) { PicoNetwork.installed(host,PicoNetwork.ROUTER) }
    LaunchedEffect(revision,state.connected,refresh) {
        do {
            network = withContext(Dispatchers.IO) { runCatching { PicoNetwork.local(host) }.getOrDefault(PicoNetwork.Local()) }
            if (!state.connected) break
            Unit
            delay(3000)
        } while (true)
    }
    Split(wide,{
        Group("UU 主机加速 · 路由器与加速盒",Icons.Rounded.Router) {
            StateLine("头显网络",network.type,network.available)
            StateLine("系统 VPN",if (network.vpn) "已连接" else "未连接",!network.vpn)
            Note("将头显连接到已启用 UU 插件的路由器或加速盒。用手机打开 UU 主机加速 App，检查这台设备是否出现在列表。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Launch(if (reveal) "隐藏地址" else "显示地址",Icons.Rounded.Visibility,enabled = network.available) { reveal = !reveal }
                Launch("刷新",Icons.Rounded.Refresh) { refresh++ }
            }
            if (reveal && network.available) {
                StateLine("头显 IPv4",network.ip ?: "暂不可用",network.ip != null)
                StateLine("网关",network.gateway ?: "暂不可用",network.gateway != null)
            }
            Note("若手机端有对应设备，可对照头显地址选择游戏。支持的设备类型、游戏与加速状态以 UU 显示为准。",Sky)
            if (network.vpn) Note("当前 VPN 可能改变路由器看到的流量。请确认要使用的连接方式。",Hint)
            Note("Steam 的掌机界面不会改变路由器识别到的硬件。若设备未列出，请在 UU 中反馈 PICO 兼容性。")
        }
        Group("网易 UU 官方入口",Icons.Rounded.Speed) {
            Note("账号、会员、可用节点和实际线路由 UU 提供。")
            Launch(if (uu) "打开 UU 加速器" else "前往 UU 官网",Icons.Rounded.OpenInNew,true,modifier = Modifier.fillMaxWidth()) {
                if (!PicoNetwork.openUu(host,PicoNetwork.UU)) host.notifyUser("请在浏览器访问 uu.163.com")
            }
            if (box) Launch("打开 UU 主机加速",Icons.Rounded.Router,modifier = Modifier.fillMaxWidth()) {
                if (!PicoNetwork.openUu(host,PicoNetwork.ROUTER)) host.notifyUser("无法打开 UU")
            }
        }
    },{
        Group("Clash VPN",Icons.Rounded.VpnLock) {
            Note("内置 Mihomo 核心，仅代理 DroidDeck（含 Steam 游戏），需要系统 VPN 授权。")
            StateLine("状态",state.phase,state.connected)
            var showImport by remember { mutableStateOf(false) }
            var chooseGroup by remember { mutableStateOf(false) }
            var chooseNode by remember { mutableStateOf(false) }
            var groupName by remember { mutableStateOf("") }
            var forget by remember { mutableStateOf(false) }
            val group = clash.groups.firstOrNull { it.name == groupName } ?: clash.groups.firstOrNull()
            val editable = !state.connected && !state.busy
            if (state.ready || state.connected) {
                StateLine("配置来源",if (clash.subscribed) "URL 订阅" else "本地 YAML",true)
                if (clash.updated > 0) {
                    val date = remember(clash.updated) {
                        java.text.DateFormat.getDateTimeInstance().format(java.util.Date(clash.updated))
                    }
                    Note("最近导入 / 更新：$date")
                }
                if (clash.globalOnly) Note("全局节点模式：不使用远程规则和提供器。",Sky)
                if (group != null) {
                    StateLine("代理组",group.name,true)
                    StateLine("当前节点",clash.selected[group.name] ?: "未选择",true)
                    if (clash.groups.size > 1)
                        Launch("选择代理组",Icons.Rounded.List,enabled = editable,modifier = Modifier.fillMaxWidth()) { chooseGroup = true }
                    Launch("选择节点",Icons.Rounded.Tune,enabled = editable,modifier = Modifier.fillMaxWidth()) { chooseNode = true }
                    if (state.connected) Note("断开后可选择其他节点，再重新连接。")
                } else Note("此配置未包含手动选择代理组。")
            }
            if (!state.connected) {
                Launch("从 URL 导入订阅",Icons.Rounded.Link,true,!state.busy,Modifier.fillMaxWidth()) { showImport = true }
                if (clash.subscribed)
                    Launch("更新订阅",Icons.Rounded.Refresh,enabled = !state.busy,modifier = Modifier.fillMaxWidth()) { PicoClash.refresh(host) }
                Launch("导入本地 YAML",Icons.Rounded.FileOpen,enabled = !state.busy,modifier = Modifier.fillMaxWidth()) { host.pick(true) }
                if (network.vpn) Note("当前已有 VPN，连接前请先断开。",Hint)
                Launch("连接 VPN",Icons.Rounded.VpnLock,true,state.ready && !state.busy && !network.vpn,Modifier.fillMaxWidth()) { host.connectVpn() }
                if (state.ready) Launch("删除订阅 / 配置",Icons.Rounded.DeleteOutline,enabled = !state.busy) { forget = true }
            } else {
                Launch("断开 VPN",Icons.Rounded.LinkOff,enabled = !state.busy,modifier = Modifier.fillMaxWidth()) { PicoClash.disconnect(host) }
            }
            if (showImport) {
                var url by remember { mutableStateOf("") }
                var visible by remember { mutableStateOf(false) }
                var globalOnly by remember { mutableStateOf(false) }
                AlertDialog(onDismissRequest = { showImport = false },
                    title = { Text("导入 Clash 订阅") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("粘贴服务商提供的 HTTPS Clash / Mihomo YAML 订阅链接。链接可能包含账号令牌，请勿分享。")
                            OutlinedTextField(value = url, onValueChange = { if (it.length <= 8192) url = it },
                                label = { Text("订阅 URL") }, singleLine = true,
                                visualTransformation = if (visible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                                trailingIcon = { IconButton(onClick = { visible = !visible }) {
                                    Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,"显示或隐藏链接")
                                } })
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = globalOnly,onCheckedChange = { globalOnly = it })
                                Text("全局节点模式（仅内联节点，忽略规则）")
                            }
                            Text("若规则集或远程规则不兼容，可选择全局节点模式。纯远程节点提供器暂不支持。")
                        }
                    },
                    confirmButton = { TextButton(enabled = runCatching { PicoClashSubscription.validate(url) }.isSuccess,
                        onClick = {
                            PicoClash.subscribe(host,url,globalOnly)
                            url = ""
                            showImport = false
                        }) { Text("下载并导入") } },
                    dismissButton = { TextButton(onClick = { showImport = false }) { Text("取消") } })
            }
            if (chooseGroup) SearchChoiceDialog("选择代理组",clash.groups.map { it.name },group?.name,
                { chooseGroup = false }) { groupName = it; chooseGroup = false }
            if (chooseNode && group != null) SearchChoiceDialog("选择节点",group.choices,clash.selected[group.name],
                { chooseNode = false }) { PicoClash.select(host,group.name,it); chooseNode = false }
            if (forget) AlertDialog(onDismissRequest = { forget = false }, title = { Text("删除已保存的订阅？") },
                text = { Text("将删除本地订阅链接、节点配置与选择记录，不影响其他 VPN 应用。") },
                confirmButton = { TextButton(onClick = { PicoClash.clear(host); forget = false }) { Text("删除") } },
                dismissButton = { TextButton(onClick = { forget = false }) { Text("取消") } })
            Note("订阅及节点信息仅保存在本应用私有目录。导入、更新不会自动连接。")
        }
    })
}

@Composable
private fun GameCompatibilityButton(host: PicoHubActivity, allowed: Boolean) {
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<PicoGameCompatibility.Catalog?>(null) }
    var game by remember { mutableStateOf<PicoGameCompatibility.Game?>(null) }
    var selected by remember { mutableStateOf<PicoGameCompatibility.Option?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun dismiss() {
        catalog = null
        game = null
        selected = null
    }
    Launch(if (busy) "正在处理…" else "按游戏选择 Proton", Icons.Rounded.Tune,
        enabled = allowed && !busy, modifier = Modifier.fillMaxWidth()) {
        busy = true
        scope.launch {
            val data = withContext(Dispatchers.IO) { runCatching { PicoGameCompatibility.catalog(host) }.getOrNull() }
            busy = false
            when {
                data == null -> host.notifyUser("游戏设置暂时无法读取，已保留原配置")
                data.games.isEmpty() -> host.notifyUser("尚未找到已安装的 Steam 游戏")
                else -> catalog = data
            }
        }
    }
    val data = catalog ?: return
    val current = game
    val choice = selected
    when {
        current == null -> SearchChoiceDialog("选择已安装的游戏", data.games.map { it.label }, null, ::dismiss) { label ->
            game = data.games.singleOrNull { it.label == label }
        }
        choice == null -> SearchChoiceDialog(current.title, data.options.map { it.label }, data.selected(current),
            { game = null }) { label -> selected = data.options.singleOrNull { it.label == label } }
        else -> AlertDialog(onDismissRequest = { if (!busy) selected = null }, title = { Text(current.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("DD 当前设置　${data.selected(current) ?: "未指定"}")
                    Text("下次启动　${choice.label}", color = Sea, fontWeight = FontWeight.Bold)
                    Text(PicoGameCompatibility.hint(current.id))
                    Text("仅修改这款游戏的兼容工具。切换可能更新其 Wine 环境，请先确认存档已同步。")
                }
            },
            confirmButton = {
                TextButton(enabled = allowed && !busy, onClick = {
                    busy = true
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching { PicoGameCompatibility.apply(host, current, choice, data) }.isSuccess
                        }
                        busy = false
                        dismiss()
                        host.notifyUser(if (saved) "已保存，仅对 ${current.title} 生效" else "无法保存，请结束会话并重新检查已安装组件")
                        host.refreshFacts()
                    }
                }) { Text("仅应用于这个游戏") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { selected = null }) { Text("返回") } })
    }
}

@Composable
private fun SearchChoiceDialog(title: String, choices: List<String>, selected: String?,
                              onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val matches = remember(choices,query) { choices.distinct().filter { it.contains(query,true) } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = query,onValueChange = { query = it },
                    label = { Text("搜索") },singleLine = true,modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    items(matches) { name ->
                        Row(Modifier.fillMaxWidth().clickable { onSelect(name) }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = name == selected,onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(name)
                        }
                    }
                }
                if (matches.isEmpty()) Text("没有匹配结果")
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
