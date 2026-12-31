package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import com.itoolverse.sabsorted.messaging.fake.posting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val OPEN = AlertPrivacy()

class AlertButtonsTest {
    private fun buttons(
        alert: NewAlert,
        privacy: AlertPrivacy = OPEN,
        sim: ReplySim = ReplySim.Direct(),
        isReduced: Boolean = false,
        isLocked: Boolean = false,
    ) = AlertButtons.of(alert.posting(), AlertFacts(privacy, sim, isReduced = isReduced, isLocked = isLocked))

    private fun kinds(taps: List<AlertTap>) = taps.map { it.kind }

    private val copy = TapKind.COPY
    private val reply = TapKind.REPLY
    private val read = TapKind.MARK_READ

    @Test
    fun `no code from a number has reply and mark read`() {
        assertEquals(listOf(reply, read), kinds(buttons(made())))
    }

    @Test
    fun `codes come first and at most three buttons are offered`() {
        assertEquals(listOf(copy, reply, read), kinds(buttons(made(codes = codes("1111")))))
        assertEquals(listOf(copy, copy, reply), kinds(buttons(made(codes = codes("1111", "2222")))))
        assertEquals(listOf(copy, copy, reply), kinds(buttons(made(codes = codes("1111", "2222", "3333")))))
    }

    @Test
    fun `from a sender name there is no reply`() {
        val bank = "AX-MADEBK-S"
        assertEquals(listOf(read), kinds(buttons(made(sender = bank))))
        assertEquals(listOf(copy, read), kinds(buttons(made(sender = bank, codes = codes("1111")))))
        assertEquals(listOf(copy, copy, read), kinds(buttons(made(sender = bank, codes = codes("1111", "2222")))))
        assertEquals(listOf(read), kinds(buttons(made(sender = null))))
        assertEquals(listOf(read), kinds(buttons(made(sender = "  "))))
    }

    @Test
    fun `a short code and a number with marks around it can be answered`() {
        assertTrue(TapKind.REPLY in kinds(buttons(made(sender = "56767"))))
        assertTrue(TapKind.REPLY in kinds(buttons(made(sender = "\u202A+1 (555) 010-0001\u202C"))))
    }

    @Test
    fun `each copy button carries its own code`() {
        val taps = buttons(made(codes = codes("1111", "2222"))).filter { it.kind == copy }

        assertEquals(listOf("1111", "2222"), taps.map { it.code })
        assertEquals(listOf(0, 1), taps.map { it.index })
    }

    @Test
    fun `two alerts never share a code`() {
        val first = buttons(made(madeKey(1), codes = codes("1111", "2222"))).filter { it.kind == copy }
        val second = buttons(made(madeKey(2), codes = codes("3333", "4444"))).filter { it.kind == copy }

        assertEquals(listOf(madeKey(1).tag to "1111", madeKey(1).tag to "2222"), first.map { it.tag to it.code })
        assertEquals(listOf(madeKey(2).tag to "3333", madeKey(2).tag to "4444"), second.map { it.tag to it.code })
    }

    @Test
    fun `every button says which alert it is and which posting was heard`() {
        val taps = buttons(made(codes = codes("1111")))

        assertEquals(List(3) { madeKey().tag to 40L }, taps.map { it.tag to it.heard })
    }

    @Test
    fun `with copy buttons off there is none`() {
        val off = OPEN.copy(copyButtonInAlerts = false)

        assertEquals(listOf(reply, read), kinds(buttons(made(codes = codes("1111", "2222")), off)))
    }

    @Test
    fun `under app lock one copy button names no code and asks to unlock, and reply opens the chat`() {
        val locked = AlertPrivacy(appLock = true, copyCodesWhileLocked = true)

        val taps = buttons(made(codes = codes("1111", "2222")), locked)

        assertEquals(listOf(copy, TapKind.CHAT, read), kinds(taps))
        assertEquals(null, taps.first().code)
        assertTrue(taps.first().unlockFirst)
    }

    @Test
    fun `copy asks to unlock a locked phone unless allowed there`() {
        val code = made(codes = codes("1111"))

        assertEquals(true, buttons(code).first().unlockFirst)
        assertEquals(false, buttons(code, OPEN.copy(copyCodesWhileLocked = true)).first().unlockFirst)
    }

    @Test
    fun `whether copy asks to unlock is the setting's and app lock's alone, on a locked phone too`() {
        val code = made(codes = codes("1111"))

        listOf(false, true).forEach { isLocked ->
            listOf(false, true).forEach { appLock ->
                listOf(false, true).forEach { allowed ->
                    val privacy = AlertPrivacy(appLock = appLock, copyCodesWhileLocked = allowed)

                    val tap = buttons(code, privacy, isLocked = isLocked).first()

                    val case = "locked $isLocked, app lock $appLock, allowed $allowed"
                    assertEquals(case, appLock || !allowed, tap.unlockFirst)
                }
            }
        }
    }

    @Test
    fun `only app lock sends copy through the app`() {
        val code = made(codes = codes("1111"))

        assertEquals(false, buttons(code).first().asksApp)
        assertEquals(true, buttons(code, AlertPrivacy(appLock = true)).first().asksApp)
    }

    @Test
    fun `while locked one copy button carries the first code and asks to unlock`() {
        val taps = buttons(made(codes = codes("1111", "2222")), isLocked = true)

        assertEquals(listOf(copy, reply, read), kinds(taps))
        assertEquals(Triple("1111", true, false), taps.first().let { Triple(it.code, it.unlockFirst, it.asksApp) })
    }

    @Test
    fun `while locked, with hiding on the lock screen off, both copy buttons are there`() {
        val shown = OPEN.copy(hideOnLockScreen = false)

        assertEquals(
            listOf(copy, copy, reply),
            kinds(buttons(made(codes = codes("1111", "2222")), shown, isLocked = true)),
        )
    }

    @Test
    fun `while locked a last copy keeps its copy buttons`() {
        val last = made(AlertKey.LastCopy("x", 1), codes = codes("1111", "2222"), content = AlertContent.LAST_COPY)

        assertEquals(listOf(copy, copy), kinds(buttons(last, isLocked = true)))
    }

    @Test
    fun `an answer that is not in yet leaves reply where it will stay, opening the chat`() {
        val two = made(codes = codes("1111", "2222"))

        assertEquals(listOf(copy, copy, TapKind.CHAT), kinds(buttons(two, sim = ReplySim.NotYet)))
        assertEquals(listOf(TapKind.CHAT, read), kinds(buttons(made(), sim = ReplySim.NotYet)))
    }

    @Test
    fun `reply names the SIM or opens the chat`() {
        assertEquals(listOf(TapKind.CHAT, read), kinds(buttons(made(), sim = ReplySim.OpenChat)))
        val named = buttons(made(), sim = ReplySim.Direct(subId = 7, slot = 2)).first()
        assertEquals(Triple(reply, 7, 2), Triple(named.kind, named.subId, named.slot))
    }

    @Test
    fun `no reply in the reduced state`() {
        assertEquals(listOf(read), kinds(buttons(made(), isReduced = true)))
    }

    @Test
    fun `a marked message offers mark read alone`() {
        assertEquals(listOf(read), kinds(buttons(made(mark = AlertMark.POSSIBLE_SCAM))))
        assertEquals(listOf(read), kinds(buttons(made(mark = AlertMark.MOVED_TO_SPAM))))
    }

    @Test
    fun `a code is never treated as marked`() {
        val marked = made(codes = codes("1111"), mark = AlertMark.POSSIBLE_SCAM)

        assertEquals(listOf(copy, reply, read), kinds(buttons(marked)))
    }

    @Test
    fun `a last copy offers copy alone, as anything else could take the only copy away`() {
        val last = made(AlertKey.LastCopy("x", 1), codes = codes("1111"), content = AlertContent.LAST_COPY)

        val taps = buttons(last, AlertPrivacy(appLock = true))

        assertEquals(listOf(copy), kinds(taps))
        // Its text shows in spite of app lock, so its code can be named. There is no row to read it from.
        assertEquals("1111", taps.single().code)
        assertTrue(taps.single().unlockFirst)
    }

    @Test
    fun `a message without a row has nothing to mark or answer`() {
        assertTrue(buttons(made(AlertKey.Held("f"))).isEmpty())
        assertTrue(buttons(made(AlertKey.Held("f"), content = AlertContent.NOT_KEPT_PICTURE)).isEmpty())
    }

    @Test
    fun `a group's message is answered in its chat, not in the alert`() {
        val taps = buttons(made(chatKey = "PHONE_NUMBER:+910000000001\nPHONE_NUMBER:+910000000002"))

        assertEquals(listOf(TapKind.CHAT, read), kinds(taps))
    }

    @Test
    fun `an answer typed into the alert names its chat`() {
        assertEquals("chat", buttons(made()).single { it.kind == reply }.chatKey)
    }
}
