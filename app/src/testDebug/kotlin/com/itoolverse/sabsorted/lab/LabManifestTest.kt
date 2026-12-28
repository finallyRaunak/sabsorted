// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A debug build can be installed on a phone. It must not be offered as the SMS app there, nor be
 * handed a message, so everything that would do either is switched off in the manifest.
 */
class LabManifestTest {
    private val smsActions =
        setOf(
            "android.provider.Telephony.SMS_DELIVER",
            "android.provider.Telephony.WAP_PUSH_DELIVER",
            "android.provider.Telephony.SMS_RECEIVED",
            "android.intent.action.RESPOND_VIA_MESSAGE",
            "android.intent.action.SENDTO",
        )

    private val components: List<Element> =
        listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { manifest().elements(it) }

    @Test
    fun `whatever takes part in SMS is off in the manifest`() {
        val takingPart = components.filter { component -> component.actions().any { it in smsActions } }

        assertEquals(5, takingPart.size)
        takingPart.forEach { assertEquals(it.name(), "false", it.getAttribute("android:enabled")) }
    }

    @Test
    fun `what is switched off is what the emulator switches on`() {
        val off = components.filter { it.getAttribute("android:enabled") == "false" }.map { it.name() }

        assertTrue(off.isNotEmpty())
        assertEquals(off.toSet(), LabComponents.all.map { it.name }.toSet())
    }

    private fun Element.name() = "com.itoolverse.sabsorted" + getAttribute("android:name")

    private fun Element.actions() = elements("action").map { it.getAttribute("android:name") }

    // Unit tests run with the module directory as the working directory.
    private fun manifest(): Element =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("src/debug/AndroidManifest.xml"))
            .documentElement

    private fun Element.elements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }
}
