package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.messaging.alert.AlertWay.HOLD_BACK
import com.itoolverse.sabsorted.messaging.alert.AlertWay.SILENT
import com.itoolverse.sabsorted.messaging.alert.AlertWay.SOUND
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val SENDER = "BUSINESS_HEADER:MADEUP"
private const val GROUP = "PHONE_NUMBER:+915550000001\nPHONE_NUMBER:+915550000002"

class AlertRulesTest {
    /** One choice of every input of [decide]. */
    private data class Case(
        val hasState: Boolean,
        val hasSender: Boolean,
        val blocked: Boolean,
        val trusted: Boolean,
        val muted: Boolean,
        val spam: Boolean,
        val groupMuted: Boolean,
        val isCode: Boolean,
        val isRepeat: Boolean,
    )

    private val cases =
        (0 until (1 shl 9)).map { bits ->
            fun bit(place: Int) = bits and (1 shl place) != 0
            Case(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6), bit(7), bit(8))
        }

    // The rules in their order, first match wins.
    private fun expected(case: Case): AlertWay {
        val rules =
            listOf(
                case.isRepeat to HOLD_BACK,
                !case.hasState to SOUND,
                (case.hasSender && case.blocked) to HOLD_BACK,
                case.isCode to SOUND,
                (case.hasSender && case.spam && !case.trusted) to SILENT,
                (case.hasSender && case.muted) to SILENT,
                case.groupMuted to SILENT,
            )
        return rules.firstOrNull { it.first }?.second ?: SOUND
    }

    private fun setOf(on: Boolean) = if (on) setOf(SENDER) else emptySet()

    @Test
    fun everyCombinationOfTheInputs() {
        val wrong =
            cases.filter { case ->
                val state =
                    AlertState(
                        blocked = setOf(case.blocked),
                        trusted = setOf(case.trusted),
                        muted = setOf(case.muted),
                        spam = setOf(case.spam),
                        mutedGroups = if (case.groupMuted) setOf(GROUP) else emptySet(),
                    ).takeIf { case.hasState }
                val sender = SENDER.takeIf { case.hasSender }
                decide(state, sender, GROUP, case.isCode, case.isRepeat) != expected(case)
            }

        assertEquals(emptyList<Case>(), wrong)
    }

    @Test
    fun aMessageWithoutAChatIsInNoMutedGroup() {
        assertEquals(SOUND, decide(AlertState(mutedGroups = setOf(GROUP)), SENDER, null, false, false))
    }

    @Test
    fun theSenderKeyIsThatOfTheDecisions() {
        val formatter = FakePhone()
        val keys = KeyMaker(formatter, OwnNumbers())
        val state = AlertState(simCountries = mapOf(1 to "IN", 2 to "GB"))
        val senders =
            listOf(
                "5550000001",
                "555 000-0001",
                phoneSender(1),
                foreignSender(1),
                businessSender("MADEUP", SenderType.SERVICE),
                "56161",
                "made-up@example.com",
            )
        for (sender in senders) {
            for (subId in listOf(1, 2, 3, null)) {
                val country = state.simCountries[subId]
                assertEquals(keys.senderKey(sender, country)?.value, state.senderKeyOf(sender, subId, formatter))
            }
        }
        assertEquals("PHONE_NUMBER:+445550000001", state.senderKeyOf("5550000001", 2, formatter))
    }

    @Test
    fun noSenderHasNoKey() {
        assertNull(AlertState().senderKeyOf(null, 1, FakePhone()))
        assertNull(AlertState().senderKeyOf(" ", 1, FakePhone()))
    }

    @Test
    fun withoutAStateNothingPrivateIsShownOrCopied() {
        val none: AlertState? = null

        assertEquals(
            AlertPrivacy(
                appLock = true,
                hideOnLockScreen = true,
                copyCodesAutomatically = false,
                copyCodesWhileLocked = false,
                copyButtonInAlerts = true,
            ),
            none.privacy(),
        )
    }

    @Test
    fun aStateGivesItsOwnPrivacy() {
        val privacy = AlertPrivacy(false, false, true, true, false)

        assertEquals(privacy, AlertState(privacy = privacy).privacy())
    }
}
