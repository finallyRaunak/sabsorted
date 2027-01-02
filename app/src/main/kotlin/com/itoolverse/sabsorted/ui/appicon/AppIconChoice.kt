package com.itoolverse.sabsorted.ui.appicon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.itoolverse.sabsorted.MainActivity

/** Which app icon the launcher shows. Android itself keeps the choice. */
class AppIconChoice(
    context: Context,
) {
    private val chooser = IconChooser(PackageSwitches(context.applicationContext))

    fun current(): AppIcon = chooser.current()

    fun choose(icon: AppIcon) = chooser.choose(icon)
}

private class PackageSwitches(
    private val context: Context,
) : IconSwitches {
    override fun read(icon: AppIcon): Switch =
        when (context.packageManager.getComponentEnabledSetting(component(icon))) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> Switch.DEFAULT
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> Switch.ON
            else -> Switch.OFF
        }

    override fun write(
        icon: AppIcon,
        on: Boolean,
    ) {
        val state =
            if (on) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
        context.packageManager.setComponentEnabledSetting(component(icon), state, PackageManager.DONT_KILL_APP)
    }

    // A relative name in the manifest is under the code's package, which need not be the installed app's id.
    private fun component(icon: AppIcon) =
        ComponentName(context.packageName, MainActivity::class.java.name.substringBeforeLast('.') + icon.aliasName)
}
