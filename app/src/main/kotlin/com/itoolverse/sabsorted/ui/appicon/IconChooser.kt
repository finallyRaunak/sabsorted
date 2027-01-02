package com.itoolverse.sabsorted.ui.appicon

internal enum class Switch { DEFAULT, ON, OFF }

internal interface IconSwitches {
    fun read(icon: AppIcon): Switch

    /** In the order given, or all at once where Android can. */
    fun write(changes: List<Pair<AppIcon, Boolean>>)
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
        switches.write(listOf(icon to true) + before.filter { it != icon }.map { it to false })
    }

    /**
     * Where a change stopped half way and more than one icon is on, leaves one: the first that is not Blue, as
     * that is the one that was chosen, or on its way to being chosen.
     */
    fun repair() {
        val on = on()
        if (on.size < 2) return
        val kept = on.first { it != AppIcon.BLUE }
        switches.write(on.filter { it != kept }.map { it to false })
    }

    // DEFAULT is what the manifest says: only Blue is enabled there.
    private fun on(): List<AppIcon> =
        AppIcon.entries.filter {
            val switch = switches.read(it)
            switch == Switch.ON || (switch == Switch.DEFAULT && it == AppIcon.BLUE)
        }
}
