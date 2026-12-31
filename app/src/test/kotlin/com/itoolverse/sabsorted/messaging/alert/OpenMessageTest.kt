package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val TAG = "SMS:5:1000"

class OpenMessageTest {
    private fun want(
        action: String? = "MESSAGE",
        vararg extras: Pair<String, Any?> = arrayOf(EXTRA_TAG to TAG, EXTRA_HEARD to 7L),
    ) = alertWant(action, mapOf(*extras)::get)

    private fun of(
        kind: TapKind,
        tag: String,
        vararg more: Pair<String, Any?>,
    ) = want(kind.name, EXTRA_TAG to tag, EXTRA_HEARD to 7L, *more)!!

    @Test
    fun aMessageIsNamedByKindIdAndDate() {
        val expected = OpenTarget.Message(MessageRef(MessageKind.MMS, 5), 1000)

        assertEquals(expected, of(TapKind.MESSAGE, "MMS:5:1000").target())
    }

    @Test
    fun aHeldMessageALastCopyAndTheSummaryOpenTheApp() {
        listOf("HELD:abc", "LAST:abc:1", SUMMARY_TAG, "CHAT:abc", "UNSENT:4").forEach {
            assertEquals(it, OpenTarget.App, of(TapKind.MESSAGE, it).target())
            assertEquals(it, OpenTarget.App, of(TapKind.APP, it).target())
        }
    }

    @Test
    fun aChatIsNamedByItsKeyOrByTheMessageOfTheAlert() {
        val named = of(TapKind.CHAT, "UNSENT:4", EXTRA_CHAT to "a chat").target()
        val ofMessage = of(TapKind.CHAT, TAG).target()

        assertEquals(OpenTarget.Chat("a chat", null), named)
        assertEquals(OpenTarget.Chat(null, OpenTarget.Message(MessageRef(MessageKind.SMS, 5), 1000)), ofMessage)
        assertEquals(OpenTarget.App, of(TapKind.CHAT, "HELD:abc").target())
    }

    @Test
    fun whatIsNotOursIsNothing() {
        assertNull(want(null))
        assertNull(want("android.intent.action.MAIN"))
        assertNull(want("MESSAGE", EXTRA_HEARD to 7L))
        assertNull(want("MESSAGE", EXTRA_TAG to TAG))
        assertNull(want("MESSAGE", EXTRA_TAG to 5, EXTRA_HEARD to 7L))
        assertNull(want("MESSAGE", EXTRA_TAG to TAG, EXTRA_HEARD to "7"))
        listOf(
            "",
            "SMS:5",
            "SMS:x:1",
            "SMS:0:1",
            "PUSH:1:2",
            "LAST:abc",
            "UNSENT:x",
            "SMS:1:2:3",
            "HELD:" + "a".repeat(300),
        ).forEach { assertNull(it, want("MESSAGE", EXTRA_TAG to it, EXTRA_HEARD to 7L)) }
    }

    @Test
    fun anExtraThatCannotBeReadDoesNotThrow() {
        assertNull(alertWant("MESSAGE", { error("made-up") }))
        val read =
            alertWant("REPLY", { name ->
                when (name) {
                    EXTRA_TAG -> TAG
                    EXTRA_HEARD -> 7L
                    else -> error("made-up")
                }
            }) { error("made-up") }

        assertNull(read!!.text)
        assertNull(read.subId)
        assertFalse(read.unlockFirst)
    }

    @Test
    fun aCodeThatIsNoCodeIsLeftOutAndATextIsCutOnlyPastTheLimit() {
        assertNull(of(TapKind.COPY, TAG, EXTRA_CODE to "").code)
        assertNull(of(TapKind.COPY, TAG, EXTRA_CODE to "1".repeat(100)).code)
        assertEquals("1234", of(TapKind.COPY, TAG, EXTRA_CODE to "1234").code)
        val long = alertWant("REPLY", mapOf(EXTRA_TAG to TAG, EXTRA_HEARD to 7L)::get) { "a".repeat(30_000) }

        assertEquals(20_001, long!!.text!!.length)
    }

    @Test
    fun nothingOfTheTextOrCodeIsPrinted() {
        val read =
            alertWant("REPLY", mapOf(EXTRA_TAG to TAG, EXTRA_HEARD to 7L, EXTRA_CHAT to "secret chat")::get) {
                "secret text"
            }!!

        assertFalse(read.toString().contains("secret"))
        assertFalse(OpenTarget.Chat("secret chat", null).toString().contains("secret"))
    }

    @Test
    fun noExtrasOfAStrangerThrow() {
        val random = Random(1)
        val values =
            listOf<Any?>(null, 1, 1L, "", "x", TAG, ":::", -1L, Long.MAX_VALUE, true, 2.0, byteArrayOf(1), "a\u0000b")
        val names = listOf(EXTRA_TAG, EXTRA_HEARD, EXTRA_CHAT, EXTRA_CODE, EXTRA_SUB, EXTRA_INDEX, EXTRA_UNLOCK)
        val actions = TapKind.entries.map { it.name } + listOf(null, "", "x")
        var read = 0
        repeat(20_000) {
            val extras = names.associateWith { values.random(random) }
            alertWant(actions.random(random), extras::get)?.let {
                it.target()
                read++
            }
        }

        assertTrue(read > 0)
    }
}
