package com.itoolverse.sabsorted

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import com.itoolverse.sabsorted.data.sync.ImportSource
import com.itoolverse.sabsorted.messaging.alert.AlertActionSource
import com.itoolverse.sabsorted.messaging.hand.EndSource
import com.itoolverse.sabsorted.messaging.mms.DownloadSource
import com.itoolverse.sabsorted.messaging.receive.HeldSource
import com.itoolverse.sabsorted.messaging.receive.SystemSource
import com.itoolverse.sabsorted.messaging.send.QuickReplySource
import com.itoolverse.sabsorted.messaging.send.ResultsSource
import com.itoolverse.sabsorted.messaging.send.SendingSource
import com.itoolverse.sabsorted.ui.appicon.AppIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** A part that is not declared, or that finds no source in the application, drops what Android hands it in silence. */
class ManifestTest {
    private val pkg = "com.itoolverse.sabsorted"

    private val declared: Map<String, Element> =
        listOf("activity", "service", "receiver")
            .flatMap { manifest().elements(it) }
            .associateBy { pkg + it.getAttribute("android:name") }

    @Test
    fun `every receiver, service and screen of the app is declared`() {
        val root = File("src/main/kotlin")
        val kinds = listOf(BroadcastReceiver::class.java, Service::class.java, Activity::class.java)
        val written =
            root
                .walk()
                .filter { it.extension == "kt" }
                .flatMap { file ->
                    val name = Regex("""^class (\w+)""", RegexOption.MULTILINE)
                    val folder =
                        file.parentFile
                            .relativeTo(root)
                            .path
                            .replace('/', '.')
                    name.findAll(file.readText()).map { "$folder.${it.groupValues[1]}" }
                }.filter { name ->
                    val type = Class.forName(name, false, javaClass.classLoader)
                    kinds.any { it.isAssignableFrom(type) }
                }.toSet()

        // This one is registered while the process lives.
        assertEquals(written - "$pkg.PhoneWatch", declared.keys)
    }

    @Test
    fun `what another app could reach asks for a permission that only Android holds`() {
        val open = declared.filterValues { it.getAttribute("android:exported") == "true" }.keys - "$pkg.MainActivity"

        assertEquals(
            mapOf(
                "SmsDeliverReceiver" to "BROADCAST_SMS",
                "SmsReceivedReceiver" to "BROADCAST_SMS",
                "SmsRejectedReceiver" to "BROADCAST_SMS",
                "NoticeReceiver" to "BROADCAST_WAP_PUSH",
                "NoticeReceivedReceiver" to "BROADCAST_WAP_PUSH",
                "QuickReplyService" to "SEND_RESPOND_VIA_MESSAGE",
                // Needs none: only Android can send any of what it listens to. The change of the SMS app comes from the
                // phone's own process, which reaches no part that is closed.
                "SystemReceiver" to "",
            ),
            open.associate { name ->
                val asks = declared.getValue(name).getAttribute("android:permission")
                name.substringAfterLast('.') to asks.removePrefix("android.permission.")
            },
        )
    }

    @Test
    fun `the application is the source of all that its parts ask for`() {
        val sources =
            listOf(
                EndSource::class.java,
                ImportSource::class.java,
                HeldSource::class.java,
                SystemSource::class.java,
                SendingSource::class.java,
                ResultsSource::class.java,
                DownloadSource::class.java,
                QuickReplySource::class.java,
                AlertActionSource::class.java,
            )

        assertTrue(sources.all { it.isAssignableFrom(SabSortedApplication::class.java) })
    }

    @Test
    fun `each app icon is an alias of the main screen, and only Blue starts on`() {
        val aliases = manifest().elements("activity-alias")

        assertEquals(AppIcon.entries.map { it.aliasName }, aliases.map { it.getAttribute("android:name") })
        assertEquals(
            AppIcon.entries.map { (it == AppIcon.BLUE).toString() },
            aliases.map { it.getAttribute("android:enabled") },
        )
        aliases.zip(AppIcon.entries).forEach { (alias, icon) ->
            val suffix = if (icon == AppIcon.BLUE) "" else "_" + icon.name.lowercase()
            assertEquals(".MainActivity", alias.getAttribute("android:targetActivity"))
            assertEquals("true", alias.getAttribute("android:exported"))
            assertEquals("@mipmap/ic_launcher$suffix", alias.getAttribute("android:icon"))
            assertEquals("@mipmap/ic_launcher$suffix", alias.getAttribute("android:roundIcon"))
            assertEquals(listOf("android.intent.action.MAIN"), alias.names("action"))
            assertEquals(listOf("android.intent.category.LAUNCHER"), alias.names("category"))
        }
    }

    @Test
    fun `the main screen has no launcher entry of its own and still takes what an SMS app must`() {
        val main = declared.getValue("$pkg.MainActivity")

        assertEquals("true", main.getAttribute("android:exported"))
        assertEquals(listOf("android.intent.action.SENDTO", "android.intent.action.VIEW"), main.names("action"))
        assertTrue("android.intent.category.LAUNCHER" !in main.names("category"))
    }

    private fun Element.names(tag: String) = elements(tag).map { it.getAttribute("android:name") }

    // Unit tests run with the module directory as the working directory.
    private fun manifest(): Element =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
            .documentElement

    private fun Element.elements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }
}
