package com.droiddeck.launcher.pico

import android.content.Context
import com.droiddeck.launcher.frontend.Library
import com.droiddeck.launcher.session.ComponentsManager
import com.droiddeck.launcher.session.Onboarding
import com.droiddeck.launcher.session.ProtonDefault
import com.droiddeck.launcher.session.SessionPhase
import com.droiddeck.launcher.session.SessionState

internal object PicoGameCompatibility {
    data class Game(val id: Int, val title: String) {
        val label get() = "$title  ·  $id"
    }

    data class Option(val label: String, val choice: ProtonDefault.GameChoice?)
    data class Catalog(val games: List<Game>, val options: List<Option>, val choices: Map<String, ProtonDefault.GameChoice?>) {
        fun selected(game: Game): String? {
            val key = game.id.toString()
            if (key !in choices) return null
            return options.firstOrNull { it.choice == choices[key] }?.label ?: "上次指定的版本当前不可用"
        }
    }

    fun hint(id: Int) = when (id) {
        250900 -> "可以先试 ARM64。启动片头可能需要较长时间。"
        438100 -> "当前离线包为 VRChat 准备了 x86-64。进入 VR 模式还需安装并启动 SteamVR。"
        620980 -> "需要 SteamVR。遇到图形错误时可在空间设置里调低每眼渲染分辨率。"
        else -> "先用默认版本。若某个 Windows 游戏打不开，可以只为它尝试另一版 Proton。"
    }

    fun catalog(context: Context): Catalog {
        val games = Library.steamGames(context, withShared = false).asSequence()
            .filter { it.source == Library.SOURCE_STEAM && it.appId > 0 && it.appId != 250820 && !it.soundtrack }
            .distinctBy { it.appId }.map { Game(it.appId, it.name) }
            .sortedBy { it.title.lowercase() }.toList()
        val state = ProtonDefault.state(context)
        val tools = ComponentsManager.protons(context).mapNotNull {
            val choice = ProtonDefault.GameChoice(it.valve, it.dir.name)
            if (!ProtonDefault.listed(state, choice)) null else {
                val label = if (it.valve) "Valve · ${it.dir.name}" else it.dir.name
                Option(label, choice)
            }
        }.distinctBy { it.choice }.sortedBy { it.label }
        return Catalog(games, listOf(Option("跟随默认版本", null)) + tools, ProtonDefault.gameChoices(context))
    }

    @Synchronized
    fun apply(context: Context, game: Game, option: Option, previous: Catalog) {
        val latest = catalog(context)
        check(game in latest.games && option in latest.options) { "游戏或组件已变动，请重新选择" }
        val scope = game.id.toString()
        check(previous.choices.containsKey(scope) == latest.choices.containsKey(scope) &&
            previous.choices[scope] == latest.choices[scope]) { "这款游戏的设置已变动，请刷新后重试" }
        val tool = option.choice?.let { choice ->
            ComponentsManager.protons(context).firstOrNull { it.dir.name == choice.dir && it.valve == choice.valve }
                ?: error("此 Proton 版本已经移除")
        }
        check(!SessionState.running && SessionState.phase == SessionPhase.IDLE &&
            !PicoPackages.progress.value.running && Onboarding.active.value.isEmpty()) { "请先结束 Steam 会话并等待安装完成" }
        ProtonDefault.requestGame(context, scope, tool)
    }
}
