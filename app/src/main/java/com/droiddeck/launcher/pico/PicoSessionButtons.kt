package com.droiddeck.launcher.pico

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.droiddeck.launcher.gpu.SteamVr
import com.droiddeck.launcher.session.SessionPrefs

@Composable
internal fun PicoSessionButtons(bridge: PicoSessionInput?, steam: Boolean, status: SteamVr.Status?,
                                vr: (String) -> Unit, cinema: () -> Unit, expanded: (Boolean) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var buttons by remember { mutableStateOf(false) }
    DisposableEffect(open) {
        expanded(open)
        onDispose { expanded(false) }
    }
    fun ready(): Boolean {
        if (bridge != null && (!steam || SessionPrefs.builtinPad(context))) return true
        Toast.makeText(context,"请在控制器设置启用 Xbox 360 手柄并重启本次会话",Toast.LENGTH_LONG).show()
        return false
    }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 10.dp)
                .clip(RoundedCornerShape(24.dp))
                .then(if (open) Modifier.background(Color(0xe5122334)) else Modifier)
                .horizontalScroll(rememberScrollState()).padding(if (open) 4.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (open) {
                Action("双手柄大屏", true) {
                    if (ready()) {
                        buttons = false
                        open = false
                        cinema()
                    }
                }
                Action(if (buttons) "隐藏补键" else "Xbox 补键", buttons) {
                    if (ready()) {
                        buttons = !buttons
                        open = false
                    }
                }
                if (buttons && steam && bridge != null) {
                    val route by bridge.route.collectAsState()
                    Action(route.label, route == PicoSessionInput.Route.STEAM) { bridge.toggle() }
                }
                if (steam) {
                    val label = when (status) {
                        null, SteamVr.Status.UNAVAILABLE -> "查询 SteamVR"
                        SteamVr.Status.NOT_INSTALLED -> "安装 SteamVR · 571 MB"
                        SteamVr.Status.INSTALLING -> "SteamVR 安装中"
                        SteamVr.Status.RUNNING -> "结束 SteamVR"
                        else -> "进入 SteamVR"
                    }
                    Action(label, false) {
                        when (status) {
                            SteamVr.Status.INSTALLING -> Unit
                            SteamVr.Status.NOT_INSTALLED -> { open = false; vr("install") }
                            SteamVr.Status.RUNNING -> { open = false; vr("stop") }
                            SteamVr.Status.READY -> { open = false; vr("start") }
                            else -> Toast.makeText(context,"正在检查 SteamVR 组件。请等待 Steam 启动后重试",Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = androidx.compose.ui.semantics.Role.Button) { open = !open },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(if (open) Color(0xff253e54) else Color(0xb5122334)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (open) Icons.Rounded.Close else Icons.Rounded.MoreHoriz,
                        contentDescription = if (open) "收起游戏快捷菜单" else "展开游戏快捷菜单",
                        tint = Color(0xffe0f2ff),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
        if (buttons && bridge != null) {
            AndroidView(factory = { PicoControls(it,bridge) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(.94f)
                    .aspectRatio(DeckLayout.WIDTH.toFloat()/DeckLayout.HEIGHT))
        }
    }
}

@Composable
private fun Action(label: String, on: Boolean, click: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) Color(0xff78ead9) else Color(0xff253e54))
        .clickable(onClick = click).padding(horizontal = 14.dp,vertical = 10.dp)) {
        Text(label,fontSize=15.sp,color=if (on) Color(0xff072335) else Color.White)
    }
}
