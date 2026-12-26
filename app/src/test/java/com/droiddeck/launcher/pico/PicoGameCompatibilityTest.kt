package com.droiddeck.launcher.pico

import com.droiddeck.launcher.session.ProtonDefault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PicoGameCompatibilityTest {
    private val first = PicoGameCompatibility.Game(250900, "Same")
    private val second = PicoGameCompatibility.Game(438100, "Same")
    private val own = ProtonDefault.GameChoice(false, "Proton")
    private val valve = ProtonDefault.GameChoice(true, "Proton")
    private val tools = listOf(
        PicoGameCompatibility.Option("auto", null),
        PicoGameCompatibility.Option("own", own),
        PicoGameCompatibility.Option("valve", valve),
    )
    private fun catalog(map: Map<String, ProtonDefault.GameChoice?>) =
        PicoGameCompatibility.Catalog(listOf(first, second), tools, map)

    @Test fun gamesWithTheSameTitleCannotShareAnEntry() {
        val data = catalog(mapOf("250900" to own, "438100" to valve))
        assertNotEquals(first.label, second.label)
        assertEquals("own", data.selected(first))
        assertEquals("valve", data.selected(second))
    }

    @Test fun defaultUnsetAndMissingAreDistinct() {
        assertNull(catalog(emptyMap()).selected(first))
        assertEquals("auto", catalog(mapOf("250900" to null)).selected(first))
        val missing = catalog(mapOf("250900" to own.copy(dir = "gone")))
        assertEquals("上次指定的版本当前不可用", missing.selected(first))
    }

    @Test fun hintsDoNotApplyVRChatSettingsToOtherGames() {
        assertNotEquals(PicoGameCompatibility.hint(250900), PicoGameCompatibility.hint(438100))
        assertNotEquals(PicoGameCompatibility.hint(620980), PicoGameCompatibility.hint(1))
    }
}
