package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import com.itoolverse.sabsorted.parser.AlertChannel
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

        newest.replace(AlertKey.Held("f"), made(body = "replaced")) {}
        assertEquals("update replaced", again())
    }

    @Test
    fun `a missed one is the newest where nothing is kept, or where it brings a code`() {
        newest.postMissed(made(body = "first")) {}
        assertEquals("update first", again())

        newest.postMissed(made(body = "poorer")) {}
        assertEquals("update first", again())

        newest.postMissed(made(body = "coded", codes = codes("1111"))) {}
        assertEquals("update coded", again())

        newest.postMissed(made(body = "same code", codes = codes("1111"))) {}
        assertEquals("update coded", again())
    }

    // With the poster itself: it only waits for a missed alert of one that is listed.
    private val rig = AlertRig()
    private val overPoster = NewestAlerts(rig.poster)

    private fun onScreen() =
        rig.android.posts
            .filterIsInstance<Posting.Message>()
            .last()
            .alert

    private fun settle(call: NewestAlerts.() -> Unit) {
        overPoster.call()
        rig.executor.runAll()
    }

    @Test
    fun `a missed alert without the words does not take them from the one listed`() {
        val good = made(body = "Code 1111", codes = codes("1111"))
        settle { post(good) {} }

        settle { postMissed(made(body = null)) {} }
        settle { again(good) }

        assertEquals("Code 1111", onScreen().body)
        assertEquals(listOf("1111"), onScreen().codes?.codes?.map { it.value })
    }

    @Test
    fun `a code that comes with a missed alert is kept`() {
        val plain = made(body = "Code 1111")
        settle { post(plain) {} }

        settle { postMissed(made(body = "Code 1111", codes = codes("1111"))) {} }
        settle { again(plain) }

        assertEquals(listOf("1111"), onScreen().codes?.codes?.map { it.value })
    }

    @Test
    fun `once forgotten, what was held is done again, and the poster still drops one swiped away`() {
        val held = made(body = "held")
        settle { post(held) {} }
        settle { update(made(body = "newer")) }

        overPoster.forget(held.key)
        settle { again(held) }
        assertEquals("held", onScreen().body)

        val tag = held.key.tag
        rig.poster.dismissed(
            tag,
            rig.android.posts
                .last()
                .stamp,
        )
        rig.executor.runAll()
        val posted = rig.android.posts.size
        overPoster.forget(held.key)
        settle { again(held) }

        assertEquals(posted, rig.android.posts.size)
        assertEquals(false, tag in rig.android.tags)
    }

    private fun shownCodes(key: AlertKey): List<String>? {
        val shown = rig.android.posting(key.tag) as Posting.Message
        return shown.alert.codes
            ?.codes
            ?.map { it.value }
    }

    private val plain = made(body = "Code 1111")
    private val coded = made(body = "Code 1111", codes = codes("1111"))

    @Test
    fun `an older update during the post of the code does not take it`() {
        settle { post(plain) {} }
        rig.android.beforePost = {
            rig.android.beforePost = {}
            overPoster.update(plain)
        }

        settle { post(coded) {} }
        settle { again(plain) }

        assertEquals(listOf("1111"), shownCodes(plain.key))
    }

    @Test
    fun `an older update given after the code is neither passed on nor kept`() {
        settle { post(coded) {} }
        val posted = rig.android.posts.size

        settle { update(plain) }
        assertEquals(posted, rig.android.posts.size)

        settle { again(plain) }
        assertEquals(listOf("1111"), shownCodes(plain.key))
    }

    private val scam = AlertMark.POSSIBLE_SCAM

    private fun posted() = rig.android.posting(plain.key.tag) as Posting.Message

    @Test
    fun `a mark that comes without the codes goes on with what was kept, without a sound`() {
        settle { post(coded) {} }
        val sounds = rig.android.sounds.size

        settle { update(made(body = "older", mark = scam, way = AlertWay.SILENT)) }

        assertEquals(scam, posted().alert.mark)
        assertEquals("Code 1111", posted().alert.body)
        assertEquals(AlertChannel.CODES, posted().alert.channel)
        val facts = AlertFacts(AlertPrivacy(), ReplySim.Direct(), isReduced = false, isLocked = false)
        assertEquals("1111", AlertButtons.of(posted(), facts).single { it.kind == TapKind.COPY }.code)
        assertEquals(sounds, rig.android.sounds.size)

        settle { again(coded) }
        assertEquals(scam, posted().alert.mark)
        assertEquals(listOf("1111"), shownCodes(plain.key))
    }

    @Test
    fun `a poorer one with another mark over a marked one is dropped`() {
        settle { post(made(body = "Code 1111", codes = codes("1111"), mark = scam)) {} }
        val posts = rig.android.posts.size

        settle { update(made(body = "older", mark = AlertMark.MOVED_TO_SPAM)) }

        assertEquals(posts, rig.android.posts.size)
    }

    @Test
    fun `an update that the code overtakes is followed by the code`() {
        settle { post(plain) {} }
        rig.android.onAllowed = {
            rig.android.onAllowed = {}
            overPoster.post(coded) {}
        }

        settle { update(plain) }

        assertEquals(listOf("1111"), shownCodes(plain.key))
    }

    @Test
    fun `an update with the same codes or more goes on`() {
        settle { post(coded) {} }

        settle { update(made(body = "same", codes = codes("1111"))) }
        assertEquals("same", onScreen().body)

        settle { update(made(body = "more", codes = codes("1111", "2222"))) }
        assertEquals("more", onScreen().body)
    }

    @Test
    fun `once forgotten or removed, a plain update goes on`() {
        newest.post(coded) {}
        newest.forget(coded.key)
        newest.update(plain)
        newest.post(coded) {}
        newest.remove(coded.key)
        newest.update(plain)

        val passed = listOf("post Code 1111", "update Code 1111")
        assertEquals(passed + listOf("post Code 1111", "remove", "update Code 1111"), calls)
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
