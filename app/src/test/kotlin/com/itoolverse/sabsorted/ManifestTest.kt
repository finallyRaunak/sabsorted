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
