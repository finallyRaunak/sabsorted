package com.itoolverse.sabsorted.ui.appicon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IconChooserTest {
    private class FakeSwitches(
        vararg set: Pair<AppIcon, Switch>,
    ) : IconSwitches {
        private val switches = mutableMapOf(*set)
        val calls = mutableListOf<Pair<AppIcon, Boolean>>()
        var failAt = -1

        override fun read(icon: AppIcon) = switches[icon] ?: Switch.DEFAULT

        override fun write(
            icon: AppIcon,
            on: Boolean,
        ) {
            check(calls.size != failAt) { "refused" }
            calls += icon to on
            switches[icon] = if (on) Switch.ON else Switch.OFF
            if (failAt < 0) assertTrue("no icon left", on().isNotEmpty())
        }

        // As in the manifest, only Blue is on by default.
        fun on() = AppIcon.entries.filter(::isOn)

        private fun isOn(icon: AppIcon): Boolean {
            val switch = read(icon)
            return switch == Switch.ON || (switch == Switch.DEFAULT && icon == AppIcon.BLUE)
        }
    }

    @Test
    fun `an untouched install shows Blue`() {
        assertEquals(AppIcon.BLUE, IconChooser(FakeSwitches()).current())
    }

    @Test
    fun `the new icon goes on before the old one goes off`() {
        val switches = FakeSwitches()
        val chooser = IconChooser(switches)

        chooser.choose(AppIcon.MINT)

        assertEquals(listOf(AppIcon.MINT to true, AppIcon.BLUE to false), switches.calls)
        assertEquals(AppIcon.MINT, chooser.current())
        assertEquals(listOf(AppIcon.MINT), switches.on())
    }

    @Test
    fun `choosing the one that is on changes nothing`() {
        val untouched = FakeSwitches()
        IconChooser(untouched).choose(AppIcon.BLUE)
        val chosen = FakeSwitches(AppIcon.BLUE to Switch.OFF, AppIcon.ROSE to Switch.ON)
        IconChooser(chosen).choose(AppIcon.ROSE)

        assertTrue(untouched.calls.isEmpty())
        assertTrue(chosen.calls.isEmpty())
    }

    @Test
    fun `a failure half way never leaves the app without an icon`() {
        for (failAt in 0..1) {
            val switches = FakeSwitches().also { it.failAt = failAt }

            assertThrows(IllegalStateException::class.java) { IconChooser(switches).choose(AppIcon.IRIS) }

            assertTrue(switches.on().isNotEmpty())
        }
    }

    @Test
    fun `with several on, the answer is Blue and a choice leaves one`() {
        for (icon in AppIcon.entries) {
            val switches = FakeSwitches(AppIcon.MINT to Switch.ON, AppIcon.AMBER to Switch.ON)
            val chooser = IconChooser(switches)
            assertEquals(AppIcon.BLUE, chooser.current())

            chooser.choose(icon)

            assertEquals(listOf(icon), switches.on())
            assertEquals(icon, chooser.current())
        }
    }

    @Test
    fun `with none on, the answer is Blue and a choice leaves one`() {
        for (icon in AppIcon.entries) {
            val switches = FakeSwitches(AppIcon.BLUE to Switch.OFF)
            val chooser = IconChooser(switches)
            assertEquals(AppIcon.BLUE, chooser.current())

            chooser.choose(icon)

            assertEquals(listOf(icon), switches.on())
        }
    }
}
