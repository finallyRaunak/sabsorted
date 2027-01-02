package com.itoolverse.sabsorted.ui.appicon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.itoolverse.sabsorted.MainActivity

/**
 * Which app icon the launcher shows. Android itself keeps the choice.
 * The app's start will call [repair] once the setting has a page.
 */
class AppIconChoice(
    context: Context,
) {
    private val chooser = IconChooser(PackageSwitches(context.applicationContext))

    fun current(): AppIcon = chooser.current()

    fun choose(icon: AppIcon) = chooser.choose(icon)

    fun repair() = chooser.repair()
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

    // From Android 13 all in one, so that it cannot stop half way.
    override fun write(changes: List<Pair<AppIcon, Boolean>>) {
        val packages = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.setComponentEnabledSettings(
                changes.map { (icon, on) ->
                    PackageManager.ComponentEnabledSetting(component(icon), state(on), PackageManager.DONT_KILL_APP)
                },
            )
        } else {
            changes.forEach { (icon, on) ->
                packages.setComponentEnabledSetting(component(icon), state(on), PackageManager.DONT_KILL_APP)
            }
        }
    }

    private fun state(on: Boolean) =
        if (on) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }

    // A relative name in the manifest is under the code's package, which need not be the installed app's id.
    private fun component(icon: AppIcon) =
        ComponentName(context.packageName, MainActivity::class.java.name.substringBeforeLast('.') + icon.aliasName)
}
