package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

private const val TAG = "SMS:1:1000"

class AlertActionsTest {
    private val store = FakeMessageStore()
    private var hasRole = true
    private val dismissed = mutableListOf<Pair<String, Long>>()
    private val forgotten = mutableListOf<String>()
    private val dropped = mutableListOf<String>()
    private val forgottenNewest = mutableListOf<String>()
    private val copies = mutableListOf<Pair<String?, Boolean>>()

    private val settling =
        AlertSettling(
            dismissed = { tag, heard -> dismissed += tag to heard },
            forget = { forgotten += it.tag },
            drop = { dropped += it },
            forgetNewest = { forgottenNewest += it.tag },
        )

    private val actions =
        AlertActions(
            settling = settling,
            copy = { code, unlock -> copies += code to unlock },
            read =
                ReadAction(
                    store,
                    object : SmsAccess {
                        override fun isReady() = hasRole
                    },
                ),
            reply = { _ -> },
        )

    private fun add(
        id: Long,
        date: Long = 1000,
    ) = store.add(storedSms(id = id, address = "+91 00000 12345", body = "made-up $id", dateMs = date))

    private fun want(
        kind: TapKind,
        tag: String = TAG,
        heard: Long = 7,
    ) = alertWant(
        kind.name,
        mapOf(EXTRA_TAG to tag, EXTRA_HEARD to heard, EXTRA_CODE to "4821", EXTRA_UNLOCK to true)::get,
    )!!

    private fun on(want: AlertWant) = runBlocking { actions.on(want) }

    private fun rows() =
        runBlocking {
            val refs = listOf(1L, 2L).map { MessageRef(MessageKind.SMS, it) }
            (store.read(refs) as StoreAnswer.Rows).value
        }

    private fun read() = rows().filter { it.isRead }.map { it.ref.id }

    private fun assertSettled(tag: String = TAG) {
        assertEquals(listOf(tag to 7L), dismissed)
        assertEquals(listOf(tag), forgotten)
        assertEquals(listOf(tag), dropped)
        assertEquals(listOf(tag), forgottenNewest)
    }

    private fun assertUntouched() {
        assertEquals(emptyList<Pair<String, Long>>(), dismissed)
        assertEquals(emptyList<Long>(), read())
    }

    @Test
    fun aSwipeIsToldToThePosterAndTheRestForgetTheAlert() {
        add(1)

        on(want(TapKind.SWIPED))

        assertSettled()
        assertEquals(emptyList<Long>(), read())
    }

    @Test
    fun aSwipeOfTheSummaryAndOfALastCopyCounts() {
        on(want(TapKind.SWIPED, SUMMARY_TAG))
        on(want(TapKind.SWIPED, "LAST:a:1"))

        assertEquals(listOf(SUMMARY_TAG to 7L, "LAST:a:1" to 7L), dismissed)
    }

    @Test
    fun aTapSettlesTheAlertButNotAHeaderOrALastCopy() {
        listOf(TapKind.MESSAGE, TapKind.CHAT, TapKind.APP).forEach {
            actions.tapped(want(it, "CHAT:abc"))
            actions.tapped(want(it, "LAST:a:1"))
        }
        actions.tapped(want(TapKind.SWIPED))
        actions.tapped(want(TapKind.MARK_READ))

        assertUntouched()
        actions.tapped(want(TapKind.MESSAGE))
        assertSettled()
    }

    @Test
    fun markReadMarksExactlyThisMessage() {
        add(1)
        add(2)

        on(want(TapKind.MARK_READ))

        assertEquals(listOf(1L), read())
        assertSettled()
    }

    @Test
    fun aMessageReadAlreadyLosesItsAlert() {
        add(1)
        on(want(TapKind.MARK_READ))
        dismissed.clear()

        on(want(TapKind.MARK_READ))

        assertEquals(listOf(TAG to 7L), dismissed)
    }

    @Test
    fun anIdUsedAgainIsNotMarked() {
        add(1, date = 2000)

        on(want(TapKind.MARK_READ))

        assertUntouched()
    }

    @Test
    fun withoutTheRoleOrAWriteThatTakesTheAlertStays() {
        add(1)
        hasRole = false
        on(want(TapKind.MARK_READ))
        hasRole = true
        store.failNext = 1
        on(want(TapKind.MARK_READ))
        store.onCall = { if (it == "setRead") store.ready = false }
        on(want(TapKind.MARK_READ))
        store.onCall = {}
        store.ready = true

        assertUntouched()
    }

    @Test
    fun anotherMessageThatTookTheIdBeforeTheWriteIsNotMarked() {
        val ref = add(1)
        store.beforeMarking = {
            store.replaceUnannounced(ref, storedSms(id = 1, address = "+91 00000 99999", body = "other", dateMs = 1000))
        }

        on(want(TapKind.MARK_READ))

        assertUntouched()
    }

    @Test
    fun markReadOfWhatHasNoRowDoesNothing() {
        add(1)

        on(want(TapKind.MARK_READ, "HELD:abc"))
        on(want(TapKind.MARK_READ, SUMMARY_TAG))
        on(want(TapKind.MARK_READ, "MMS:1:1000"))

        assertUntouched()
        assertEquals(MessageKind.SMS, rows().single().ref.kind)
    }

    @Test
    fun copyIsGivenTheCodeAndWhetherToUnlockAndSettlesNothing() {
        on(want(TapKind.COPY))

        assertEquals(listOf<Pair<String?, Boolean>>("4821" to true), copies)
        assertUntouched()
    }

    @Test
    fun whatBelongsToTheScreenDoesNothingAtTheReceiver() {
        listOf(TapKind.MESSAGE, TapKind.CHAT, TapKind.APP).forEach { on(want(it)) }

        assertUntouched()
    }

    @Test
    fun theScreenIsToldWhereToGoAndATapSettlesTheAlert() {
        val target = actions.opened(want(TapKind.MESSAGE))

        assertEquals(OpenTarget.Message(MessageRef(MessageKind.SMS, 1), 1000), target)
        assertSettled()
    }

    @Test
    fun aCopyThatCameToTheScreenIsMadeThereAndOpensNothing() {
        assertEquals(null, actions.opened(want(TapKind.COPY)))

        assertEquals(listOf<Pair<String?, Boolean>>("4821" to true), copies)
        assertUntouched()
    }

    // Under app lock the button carries no code: the app is to ask to unlock, and read it.
    @Test
    fun aCopyWithoutACodeOpensTheMessage() {
        val bare = alertWant(TapKind.COPY.name, mapOf(EXTRA_TAG to TAG, EXTRA_HEARD to 7L)::get)!!

        assertEquals(OpenTarget.Message(MessageRef(MessageKind.SMS, 1), 1000), actions.opened(bare))
        assertEquals(emptyList<Pair<String?, Boolean>>(), copies)
        assertUntouched()
    }

    @Test
    fun whatBelongsToTheReceiverOpensNothing() {
        listOf(
            TapKind.SWIPED,
            TapKind.MARK_READ,
            TapKind.REPLY,
        ).forEach { assertEquals(null, actions.opened(want(it))) }

        assertUntouched()
    }
}
