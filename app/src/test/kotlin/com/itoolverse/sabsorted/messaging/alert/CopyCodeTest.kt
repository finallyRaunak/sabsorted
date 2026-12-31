package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.parser.AlertChannel
import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.FoundCode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.util.concurrent.Executor

class CopyCodeTest {
    private val copied = mutableListOf<String>()
    private val told = mutableListOf<String>()
    private var privacy = AlertPrivacy()
    private var isLocked = false
    private var sdk = 33
    private var failsClipboard = false
    private var failsLock = false

    private val copy
        get() =
            CopyCode(
                clipboard = {
                    check(!failsClipboard) { "made-up" }
                    copied += it
                },
                privacy = { privacy },
                lock = {
                    check(!failsLock) { "made-up" }
                    isLocked
                },
                notices =
                    object : CopyNotices {
                        override fun copied() = Unit.also { told += "copied" }

                        override fun unlockFirst() = Unit.also { told += "unlock" }

                        override fun inApp() = Unit.also { told += "app" }
                    },
                sdk = sdk,
            )

    @Test
    fun theCodeOfTheButtonIsCopiedAndAndroidTellsItself() {
        assertEquals(CopyEnd.COPIED, copy.button("482913", unlockFirst = false))

        assertEquals(listOf("482913"), copied)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun belowAndroid13WeTellThatItIsCopied() {
        sdk = 32

        copy.button("482913", unlockFirst = false)

        assertEquals(listOf("copied"), told)
    }

    @Test
    fun aLockedPhoneAsksToUnlockWhereTheButtonSaysSo() {
        isLocked = true
        privacy = AlertPrivacy(copyCodesWhileLocked = true)

        assertEquals(CopyEnd.LOCKED, copy.button("482913", unlockFirst = true))

        assertEquals(emptyList<String>(), copied)
        assertEquals(listOf("unlock"), told)
    }

    @Test
    fun aLockedPhoneCopiesOnlyWithCopyWhileLocked() {
        isLocked = true

        assertEquals(CopyEnd.LOCKED, copy.button("482913", unlockFirst = false))
        privacy = AlertPrivacy(copyCodesWhileLocked = true)
        assertEquals(CopyEnd.COPIED, copy.button("482913", unlockFirst = false))
        assertEquals(listOf("482913"), copied)
    }

    @Test
    fun aPhoneThatCannotBeAskedCountsAsLocked() {
        failsLock = true

        assertEquals(CopyEnd.LOCKED, copy.button("482913", unlockFirst = true))
        assertEquals(emptyList<String>(), copied)
    }

    @Test
    fun underAppLockNothingIsCopiedHere() {
        privacy = AlertPrivacy(appLock = true)

        assertEquals(CopyEnd.IN_APP, copy.button("482913", unlockFirst = false))

        assertEquals(emptyList<String>(), copied)
        assertEquals(listOf("app"), told)
    }

    @Test
    fun noCodeOrAClipboardThatFailsCopiesNothingAndTellsNothing() {
        assertEquals(CopyEnd.NOTHING, copy.button(null, unlockFirst = false))
        failsClipboard = true
        sdk = 30
        assertEquals(CopyEnd.NOTHING, copy.button("482913", unlockFirst = false))

        assertEquals(emptyList<String>(), told)
    }

    @Suppress("LongParameterList") // What the tests differ in.
    private fun alert(
        codes: List<String> = listOf("111111", "222222"),
        way: AlertWay = AlertWay.SOUND,
        received: Long? = 100,
        id: Long = 1,
        date: Long = 1000,
        content: AlertContent = AlertContent.TEXT,
        key: AlertKey = AlertKey.Row(MessageRef(MessageKind.SMS, id), date),
    ) = NewAlert(
        key = key,
        chatKey = "chat",
        sender = "+91 00000 12345",
        body = "made-up",
        codes = CodeResult(codes.map { FoundCode(it, null, Instant.EPOCH, false) }, false, null),
        channel = AlertChannel.CODES,
        way = way,
        listDateMs = date,
        receivedElapsedMs = received,
        subId = 1,
        content = content,
    )

    private val automatic = AlertPrivacy(copyCodesAutomatically = true)
    private val alerts = FakeMessageAlerts()
    private val waiting = mutableListOf<Runnable>()

    private fun posting() = AutoCopyingAlerts(alerts, copy, Executor { waiting += it })

    private fun post(vararg made: NewAlert) {
        val posting = posting()
        made.forEach { posting.post(it) {} }
        while (waiting.isNotEmpty()) waiting.removeAt(0).run()
    }

    @Test
    fun automaticCopyIsOffByDefault() {
        post(alert())

        assertEquals(emptyList<String>(), copied)
    }

    @Test
    fun theFirstCodeIsCopiedAfterTheAlertWasPosted() {
        privacy = automatic

        posting().post(alert()) {}

        assertEquals(1, alerts.posted.size)
        assertEquals(emptyList<String>(), copied)
        waiting.single().run()
        assertEquals(listOf("111111"), copied)
    }

    @Test
    fun automaticCopyIsNotUnderAppLockAndWhileLockedOnlyWithThatSetting() {
        privacy = automatic.copy(appLock = true)
        post(alert())
        privacy = automatic
        isLocked = true
        post(alert())

        assertEquals(emptyList<String>(), copied)
        privacy = automatic.copy(copyCodesWhileLocked = true)
        post(alert())
        assertEquals(listOf("111111"), copied)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun onlyACodeJustReceivedAndNotHeldBackIsCopied() {
        privacy = automatic

        post(
            alert(way = AlertWay.HOLD_BACK),
            alert(received = null),
            alert(codes = emptyList()),
            alert(content = AlertContent.PICTURE_WAITING),
        )

        assertEquals(emptyList<String>(), copied)
    }

    @Test
    fun theSameCodeOfTheSameMessageIsNotCopiedOverWhatCameAfterIt() {
        privacy = automatic
        val posting = posting()

        posting.post(alert()) {}
        posting.post(alert()) {}
        waiting.forEach { it.run() }

        assertEquals(listOf("111111"), copied)
        assertEquals(2, alerts.posted.size)
    }

    // Two picture messages of one second, or a clock that is far behind.
    @Test
    fun anotherMessageOfTheSameTimeIsCopiedToo() {
        privacy = automatic

        post(alert(), alert(codes = listOf("333333"), id = 2))

        assertEquals(listOf("111111", "333333"), copied)
    }

    @Test
    fun theRowThatTakesTheAlertOfAHeldCopyIsNotCopiedAgain() {
        privacy = automatic
        val posting = posting()
        val held = AlertKey.Held("x")

        posting.post(alert(key = held)) {}
        posting.replace(held, alert()) {}
        waiting.forEach { it.run() }

        assertEquals(listOf("111111"), copied)
    }

    @Test
    fun aCopyThatCannotBeStartedLeavesTheAlertPosted() {
        privacy = automatic

        AutoCopyingAlerts(alerts, copy, Executor { error("made-up") }).post(alert()) {}

        assertEquals(1, alerts.posted.size)
    }

    private fun updating(made: () -> Unit) {
        privacy = automatic
        made()
        while (waiting.isNotEmpty()) waiting.removeAt(0).run()
    }

    private fun found(codes: List<String> = listOf("111111")) =
        alert(codes = codes, way = AlertWay.SILENT, received = null)

    @Test
    fun aCodeThatOnlySortingFoundIsCopiedOnce() {
        val posting = posting()
        updating {
            posting.post(alert(codes = emptyList())) {}
            alerts.listed += found().key.tag
            posting.update(found())
            posting.update(found())
        }

        assertEquals(listOf("111111"), copied)
    }

    @Test
    fun anUpdateDoesNotCopyWhatTheAlertAlreadyHadOrAnAlertThatIsNotShowing() {
        val posting = posting()
        isLocked = true
        updating { posting.post(alert()) {} }
        isLocked = false
        alerts.listed += found().key.tag
        updating {
            posting.update(found())
            posting.update(alert(id = 2, date = 2000, way = AlertWay.SILENT, received = null))
        }

        assertEquals(emptyList<String>(), copied)
    }

    // After a restart the alert is still showing, and what was copied since is the person's.
    @Test
    fun anUpdateOfAnAlertThisProcessDidNotPostCopiesNothing() {
        alerts.listed += found().key.tag

        updating { posting().update(found()) }

        assertEquals(emptyList<String>(), copied)
    }

    @Test
    fun aCodeIsNeverCopiedBeforeItsAlertIsGiven() {
        privacy = automatic
        val order = mutableListOf<List<String>>()
        val seeing =
            object : MessageAlerts by alerts {
                override fun post(
                    alert: NewAlert,
                    done: (AlertEnd) -> Unit,
                ) {
                    order += copied.toList()
                }

                override fun update(alert: NewAlert) {
                    order += copied.toList()
                }
            }
        val posting = AutoCopyingAlerts(seeing, copy, Executor { it.run() })

        posting.post(alert()) {}

        assertEquals(listOf(emptyList<String>()), order)
        assertEquals(listOf("111111"), copied)
    }
}
