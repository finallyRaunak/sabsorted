package com.itoolverse.sabsorted.ui.appicon

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.itoolverse.sabsorted.lab.gallery.GalleryActivity
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager

/** Robolectric's package manager, noting how it was asked. */
@Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
class NotingPackageManager : ShadowApplicationPackageManager() {
    @Implementation
    override fun setComponentEnabledSetting(
        componentName: ComponentName,
        newState: Int,
        flags: Int,
    ) {
        calls += "one"
        super.setComponentEnabledSetting(componentName, newState, flags)
    }

    @Implementation(minSdk = 33)
    override fun setComponentEnabledSettings(settings: List<PackageManager.ComponentEnabledSetting>) {
        calls += "all ${settings.size}"
        super.setComponentEnabledSettings(settings)
    }

    companion object {
        val calls = mutableListOf<String>()
    }
}

// Draws no picture: the real switch against the manifest, which only Android's package manager can read.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32, 36], application = Application::class, shadows = [NotingPackageManager::class])
class AppIconSwitchScreenshotTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val packages = context.packageManager

    @Before
    fun forget() = NotingPackageManager.calls.clear()

    // What the launcher would show.
    private fun launched(): List<String> {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        return packages
            .queryIntentActivities(main, 0)
            .map { it.activityInfo.name }
            .filter { ".icon." in it }
    }

    private fun component(icon: AppIcon) =
        ComponentName(context.packageName, "com.itoolverse.sabsorted" + icon.aliasName)

    @Test
    fun `each choice leaves the launcher that one icon, and the app is not ended`() {
        val choice = AppIconChoice(context)
        (AppIcon.entries.drop(1) + AppIcon.BLUE).forEach { icon ->
            choice.choose(icon)
            assertEquals(listOf(component(icon).className), launched())
            assertEquals(icon, choice.current())
            assertEquals(
                icon.name,
                PackageManager.DONT_KILL_APP,
                shadowOf(packages).getComponentEnabledSettingFlags(component(icon)),
            )
        }
    }

    @Test
    fun `from Android 13 a choice is one call, before it the new icon goes on first`() {
        AppIconChoice(context).choose(AppIcon.MINT)
        val sdk = android.os.Build.VERSION.SDK_INT
        assertEquals(if (sdk >= 33) listOf("all 2") else listOf("one", "one"), NotingPackageManager.calls)
    }

    private fun switchOn(icon: AppIcon) =
        packages.setComponentEnabledSetting(
            component(icon),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )

    @Test
    fun `repair leaves one icon where two are on`() {
        switchOn(AppIcon.ROSE)
        assertEquals(2, launched().size)
        AppIconChoice(context).repair()
        assertEquals(listOf(component(AppIcon.ROSE).className), launched())
    }

    @Test
    fun `the gallery repairs the icons when it opens`() {
        switchOn(AppIcon.ROSE)
        ActivityScenario.launch(GalleryActivity::class.java).use {
            assertEquals(listOf(component(AppIcon.ROSE).className), launched())
        }
    }
}
