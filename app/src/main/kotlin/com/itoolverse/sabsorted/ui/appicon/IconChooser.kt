package com.itoolverse.sabsorted.ui.appicon

internal enum class Switch { DEFAULT, ON, OFF }

internal interface IconSwitches {
    fun read(icon: AppIcon): Switch

    fun write(
        icon: AppIcon,
        on: Boolean,
    )
}

internal class IconChooser(
    private val switches: IconSwitches,
) {
    /** Blue when none or several are on. */
    fun current(): AppIcon = on().singleOrNull() ?: AppIcon.BLUE

    /** The new icon goes on first, so that a failure on the way never leaves the app without one. */
    fun choose(icon: AppIcon) {
        val before = on()
        if (before == listOf(icon)) return
        switches.write(icon, true)
        before.filter { it != icon }.forEach { switches.write(it, false) }
    }

    // DEFAULT is what the manifest says: only Blue is enabled there.
    private fun on(): List<AppIcon> =
        AppIcon.entries.filter {
            val switch = switches.read(it)
            switch == Switch.ON || (switch == Switch.DEFAULT && it == AppIcon.BLUE)
        }
}
