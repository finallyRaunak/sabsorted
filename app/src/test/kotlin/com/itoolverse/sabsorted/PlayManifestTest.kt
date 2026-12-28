// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The play build starts with all collection off and without any advertising permission. */
class PlayManifestTest {
    // Unit tests run with the module directory as the working directory.
    private val manifest: Element =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("src/play/AndroidManifest.xml"))
            .documentElement

    @Test
    fun `every collection switch is off`() {
        val switches =
            manifest.elements("meta-data").associate {
                it.getAttribute("android:name") to it.getAttribute("android:value")
            }

        val off =
            listOf(
                "firebase_crashlytics_collection_enabled",
                "firebase_analytics_collection_enabled",
                "google_analytics_adid_collection_enabled",
                "google_analytics_ssaid_collection_enabled",
                "google_analytics_automatic_screen_reporting_enabled",
                "google_analytics_default_allow_ad_personalization_signals",
                "firebase_sessions_enabled",
            ).associateWith { "false" }
        assertEquals(off, switches)
    }

    @Test
    fun `Firebase does not start by itself`() {
        val providers =
            manifest.elements("provider").associate {
                it.getAttribute("android:name") to it.getAttribute("tools:node")
            }

        assertEquals(mapOf("com.google.firebase.provider.FirebaseInitProvider" to "remove"), providers)
    }

    @Test
    fun `advertising permissions are removed`() {
        val permissions =
            manifest.elements("uses-permission").associate {
                it.getAttribute("android:name") to it.getAttribute("tools:node")
            }

        val removed =
            listOf(
                "com.google.android.gms.permission.AD_ID",
                "android.permission.ACCESS_ADSERVICES_AD_ID",
                "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
            ).associateWith { "remove" }
        assertEquals(removed, permissions)
    }

    private fun Element.elements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }
}
