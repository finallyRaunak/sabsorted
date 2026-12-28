// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Nothing the app stores may leave the phone through Android's backup or device transfer. */
class BackupRulesTest {
    private val everyDomain =
        setOf(
            "root",
            "file",
            "database",
            "sharedpref",
            "external",
            "device_root",
            "device_file",
            "device_database",
            "device_sharedpref",
        )

    @Test
    fun `cloud backup takes nothing`() {
        assertExcludesEverything(parse("res/xml/data_extraction_rules.xml").single("cloud-backup"))
    }

    @Test
    fun `device transfer takes nothing`() {
        assertExcludesEverything(parse("res/xml/data_extraction_rules.xml").single("device-transfer"))
    }

    @Test
    fun `transfer to another platform takes nothing`() {
        val section = parse("res/xml/data_extraction_rules.xml").single("cross-platform-transfer")

        assertEquals("ios", section.getAttribute("platform"))
        assertExcludesEverything(section)
    }

    @Test
    fun `backup before Android 12 takes nothing`() {
        val rules = parse("res/xml/backup_rules.xml")

        assertEquals("full-backup-content", rules.tagName)
        assertExcludesEverything(rules)
    }

    @Test
    fun `manifest switches backup off and points at both rule files`() {
        val application = parse("AndroidManifest.xml").single("application")

        assertEquals("false", application.getAttribute("android:allowBackup"))
        assertEquals("@xml/data_extraction_rules", application.getAttribute("android:dataExtractionRules"))
        assertEquals("@xml/backup_rules", application.getAttribute("android:fullBackupContent"))
    }

    private fun assertExcludesEverything(section: Element) {
        assertEquals(0, section.getElementsByTagName("include").length)
        val excluded = section.elements("exclude").map { it.getAttribute("domain") to it.getAttribute("path") }
        assertEquals(everyDomain.map { it to "." }.toSet(), excluded.toSet())
    }

    // Unit tests run with the module directory as the working directory.
    private fun parse(path: String): Element =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("src/main", path))
            .documentElement

    private fun Element.elements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    private fun Element.single(tag: String): Element = elements(tag).single()
}
