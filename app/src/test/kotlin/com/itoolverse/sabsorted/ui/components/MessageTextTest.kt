package com.itoolverse.sabsorted.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageTextTest {
    @Test
    fun `only white space is nothing to send`() {
        listOf("", " ", "\n\n", "\t ", "\u00A0\u2003", "\u2028").forEach {
            assertFalse(hasSomethingToSend(it, picture = false))
        }
        listOf("a", " . ", "\n🙂", "ठीक").forEach { assertTrue(hasSomethingToSend(it, picture = false)) }
        assertTrue(hasSomethingToSend(" ", picture = true))
    }

    @Test
    fun `a switched-off link is said to be one, where it is`() {
        val text = "Go to a.example now, or b.example"
        val links = listOf(MessageLink(24, 33, off = true), MessageLink(6, 15, off = true))
        assertEquals("Go to OFF a.example now, or OFF b.example", spokenMessage(text, links, "OFF"))
    }

    @Test
    fun `a link that works, or a range outside the text, adds nothing`() {
        val text = "See a.example"
        val links = listOf(MessageLink(4, 13), MessageLink(20, 30), MessageLink(-1, 2))
        assertEquals(text, spokenMessage(text, links, "OFF"))
    }

    @Test
    fun `with one link off, every link is said to be off`() {
        val text = "Go to a.example now, or b.example"
        val links = listOf(MessageLink(6, 15), MessageLink(24, 33, off = true))
        assertEquals("Go to OFF a.example now, or OFF b.example", spokenMessage(text, links, "OFF"))
    }
}
