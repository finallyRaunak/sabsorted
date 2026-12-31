package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import org.junit.Assert.assertEquals
import org.junit.Test

class NewestAlertsTest {
    private val calls = mutableListOf<String>()

    // What a call of an update does while it is under way, once.
    private var during: (() -> Unit)? = null
    private val alerts =
        object : MessageAlerts by FakeMessageAlerts() {
            override fun post(
                alert: NewAlert,
                done: (AlertEnd) -> Unit,
            ) {
                calls.add("post ${alert.body}")
            }

            override fun postMissed(
                alert: NewAlert,
                done: (AlertEnd) -> Unit,
            ) {
                calls.add("missed ${alert.body}")
            }

            override fun replace(
                old: AlertKey,
                new: NewAlert,
                done: (AlertEnd) -> Unit,
            ) {
                calls.add("replace ${new.body}")
            }

            override fun update(alert: NewAlert) {
                calls.add("update ${alert.body}")
                during?.also { during = null }?.invoke()
            }

            override fun remove(key: AlertKey) {
                calls.add("remove")
            }
        }
    private val newest = NewestAlerts(alerts)
    private val old = made(body = "old")

    private fun again(): String {
        calls.clear()
        newest.again(old)
        return calls.joinToString()
    }

    @Test
    fun `what is done again is the newest given, by whichever call`() {
        newest.update(made(body = "updated"))
        assertEquals("update updated", again())

        newest.post(made(body = "posted")) {}
        assertEquals("update posted", again())

        newest.postMissed(made(body = "missed")) {}
        assertEquals("update missed", again())

        newest.replace(AlertKey.Held("f"), made(body = "replaced")) {}
        assertEquals("update replaced", again())
    }

    @Test
    fun `every call reaches the alerts`() {
        newest.post(made(body = "a")) {}
        newest.postMissed(made(body = "b")) {}
        newest.update(made(body = "c"))
        newest.replace(AlertKey.Held("f"), made(body = "d")) {}
        newest.remove(madeKey())

        assertEquals(listOf("post a", "missed b", "update c", "replace d", "remove"), calls)
    }

    @Test
    fun `with nothing newer known, what was held is done again`() {
        assertEquals("update old", again())
    }

    @Test
    fun `a newer one given while the old is being done again goes over it`() {
        during = { newest.post(made(body = "newer")) {} }

        assertEquals("update old, post newer, update newer", again())
    }

    @Test
    fun `what was removed is forgotten`() {
        newest.update(made(body = "updated"))
        newest.remove(madeKey())

        assertEquals("update old", again())
    }

    @Test
    fun `no more than twenty five are kept`() {
        (1L..26L).forEach { newest.update(made(madeKey(it), body = "new $it")) }
        calls.clear()

        newest.again(made(madeKey(1), body = "old"))
        newest.again(made(madeKey(2), body = "old"))

        assertEquals(listOf("update old", "update new 2"), calls)
    }
}
