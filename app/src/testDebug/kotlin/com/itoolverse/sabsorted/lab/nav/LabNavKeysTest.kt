// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.nav

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabNavKeysTest {
    private val list = listOf<LabNavKey>(LabChatList)

    @Test
    fun `a link to a message has the list and the chat behind it`() {
        assertEquals(listOf(LabChatList, LabChat(3), LabMessage(3, 8)), linkStack(chatId = 3, messageId = 8))
    }

    @Test
    fun `a link to a chat has the list behind it`() {
        assertEquals(listOf(LabChatList, LabChat(3)), linkStack(chatId = 3, messageId = null))
    }

    @Test
    fun `no ids is no link, so the screens stay as they are`() {
        assertNull(linkStack(chatId = null, messageId = null))
    }

    @Test
    fun `a chat that cannot be there ends at the list`() {
        val bad = listOf(null, 0L, -1L, Long.MIN_VALUE, LAB_MAX_ID + 1, Long.MAX_VALUE)

        bad.forEach { assertEquals("chat $it", list, linkStack(chatId = it, messageId = 8)) }
        bad.filterNotNull().forEach { assertEquals("chat $it", list, linkStack(chatId = it, messageId = null)) }
    }

    @Test
    fun `a message that is gone opens its chat`() {
        listOf(0L, -1L, Long.MIN_VALUE, LAB_MAX_ID + 1, Long.MAX_VALUE).forEach {
            assertEquals("message $it", listOf(LabChatList, LabChat(3)), linkStack(chatId = 3, messageId = it))
        }
    }

    @Test
    fun `the largest id that can be there is opened`() {
        assertEquals(LabMessage(LAB_MAX_ID, LAB_MAX_ID), linkStack(LAB_MAX_ID, LAB_MAX_ID)?.last())
    }

    @Test
    fun `an intent replayed from recents is no link`() {
        assertNull(linkStack(chatId = 3, messageId = 8, fromHistory = true))
    }

    @Test
    fun `keys of different ids differ in the text that names their saved state`() {
        assertNotEquals(LabChat(1).toString(), LabChat(2).toString())
        assertNotEquals(LabMessage(1, 2).toString(), LabMessage(2, 1).toString())
        assertEquals(LabChat(1).toString(), LabChat(1).toString())
    }

    @Test
    fun `the draft box keeps one text for each chat and outlives its holder through the saved state`() {
        val saved = SavedStateHandle()
        LabDraftsViewModel(saved).run {
            type(1, "half a mess")
            type(2, "other")
            type(2, "")
        }

        val restored = LabDraftsViewModel(saved)

        assertEquals("half a mess", restored.text(1))
        assertEquals("", restored.text(2))
        assertEquals(setOf("draft_1"), saved.keys())
    }

    @Test
    fun `the state of a chat never prints what was typed`() {
        val state = LabChatState(chatId = 3, model = 1, typedHere = 8, draft = "zqxdraft")

        assertFalse(state.toString().contains("zqxdraft"))
    }

    @Test
    fun `a link that was not shown yet comes back from the saved state`() {
        listOf(
            linkStack(chatId = -1, messageId = null),
            linkStack(chatId = 3, messageId = null),
            linkStack(chatId = 3, messageId = 8),
        ).forEach { assertEquals(it, restoredLink(savedLink(requireNotNull(it)))) }
    }

    @Test
    fun `no saved link is no link`() {
        assertNull(restoredLink(null))
    }
}
