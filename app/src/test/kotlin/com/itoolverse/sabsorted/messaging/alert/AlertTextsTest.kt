package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.FakeAlertWords
import com.itoolverse.sabsorted.messaging.fake.LIST_DATE
import com.itoolverse.sabsorted.messaging.fake.MADE_NUMBER
import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import com.itoolverse.sabsorted.messaging.fake.posting
import com.itoolverse.sabsorted.parser.AlertChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECRET_BODY = "Secret words 482913"

class AlertTextsTest {
    private val texts = AlertTexts(FakeAlertWords()) { 20 }
    private val open = AlertPrivacy()
    private val locked = AlertPrivacy(appLock = true)

    @Suppress("LongParameterList") // Each test names only what it turns.
    private fun of(
        posting: Posting,
        privacy: AlertPrivacy = open,
        sim: ReplySim = ReplySim.Direct(),
        name: String? = null,
        isSendSure: Boolean = false,
        isLocked: Boolean = false,
    ) = texts.describe(posting, AlertFacts(privacy, sim, name, isSendSure, isLocked = isLocked))

    private fun of(
        alert: NewAlert,
        privacy: AlertPrivacy = open,
    ) = of(alert.posting(), privacy)

    // Everything of a description that a person or another app can read.
    private fun AlertDescription.readable() =
        listOfNotNull(title, text, bigText, subText, publicTitle) +
            buttons.map { it.label } +
            buttons.mapNotNull { it.tap.code } +
            content.code.orEmpty()

    @Test
    fun `sender, text in full and the time of the list`() {
        val shown = of(made())

        assertEquals(MADE_NUMBER, shown.title)
        assertEquals("See you at six", shown.text)
        assertEquals("See you at six", shown.bigText)
        assertEquals(LIST_DATE, shown.whenMs)
        assertTrue(shown.autoCancel)
    }

    @Test
    fun `a known name stands for the number`() {
        assertEquals("Made Person", of(made().posting(), name = "Made Person").title)
    }

    @Test
    fun `no sender is Unknown, never empty`() {
        listOf(null, "", "   ", "\u202E\u200F").forEach {
            assertEquals("<UNKNOWN_SENDER>", of(made(sender = it)).title)
        }
    }

    @Test
    fun `direction marks and control characters are taken out, the joiners of scripts are not`() {
        val shown = of(made(sender = "A\u202EKB\u2066-\nX\u0007", body = "Code \u202E1234\u200F\nक्\u200Dष"))

        assertEquals("AKB- X", shown.title)
        assertEquals("Code 1234\nक्\u200Dष", shown.text)
    }

    @Test
    fun `a stranger's very long name and text are cut`() {
        val shown = of(made(sender = "S".repeat(5_000), body = "b".repeat(100_000)))

        assertTrue(shown.title.length <= 101)
        assertTrue(shown.text.orEmpty().length <= 1_024)
        assertTrue(shown.bigText.orEmpty().length <= 1_024)
        assertTrue(shown.title.endsWith("…"))
    }

    @Test
    fun `a name that reads like a bank gets no word of being checked`() {
        val shown = of(made(sender = "Verified SBI Bank", channel = AlertChannel.MONEY))

        assertEquals("Verified SBI Bank", shown.title)
        assertNull(shown.subText)
    }

    @Test
    fun `each kind of content has its own wording`() {
        val wording =
            mapOf(
                AlertContent.PICTURE_WAITING to "<PICTURE_WAITING>",
                AlertContent.UNREADABLE to "<UNREADABLE>",
                AlertContent.UNREADABLE_PICTURE to "<UNREADABLE_PICTURE>",
                AlertContent.NOT_KEPT_UNREADABLE to "<NOT_KEPT_UNREADABLE>",
                AlertContent.NOT_KEPT_PICTURE to "<NOT_KEPT_PICTURE>",
            )

        wording.forEach { (content, words) ->
            assertEquals(words, of(made(body = null, content = content), locked).text)
        }
        assertEquals("<PICTURE>", of(made(body = null)).text)
    }

    @Test
    fun `app lock hides the text, the code and how many there are`() {
        val alert = made(body = SECRET_BODY, codes = codes("482913", "771100"))

        val shown = of(alert, locked)

        assertEquals("<NEW_MESSAGE>", shown.text)
        assertNull(shown.bigText)
        assertEquals(listOf("<COPY_CODE>"), shown.buttons.map { it.label }.filter { "COPY" in it })
        assertFalse(shown.readable().any { "482913" in it || "771100" in it || "Secret" in it })
    }

    @Test
    fun `a picture without text says no more under app lock`() {
        assertEquals("<NEW_MESSAGE>", of(made(body = null), locked).text)
    }

    @Test
    fun `the lock screen shows the sender alone by default`() {
        val shown = of(made(body = SECRET_BODY, codes = codes("482913")))

        assertEquals(Shade.PRIVATE, shown.shade)
        assertEquals(MADE_NUMBER, shown.publicTitle)
    }

    @Test
    fun `with hiding on the lock screen off the phone's own choice holds`() {
        val shown = open.copy(hideOnLockScreen = false)

        listOf(false, true).forEach { isLocked ->
            val description = of(made().posting(), shown, isLocked = isLocked)

            assertEquals(Shade.PRIVATE, description.shade)
            assertNull(description.publicTitle)
            assertEquals("See you at six", description.text)
        }
    }

    @Test
    fun `an alert built while the phone is locked has no text, no code and no number of codes`() {
        val alert = made(body = SECRET_BODY, codes = codes("482913", "771100"))

        val shown = of(alert.posting(), isLocked = true)

        assertEquals(MADE_NUMBER, shown.title)
        assertEquals("<NEW_MESSAGE>", shown.text)
        assertNull(shown.bigText)
        assertEquals(listOf("<COPY_CODE>", "<REPLY>", "<MARK_READ>"), shown.buttons.map { it.label })
        assertTrue(shown.buttons.all { it.spoken == null })
        // The first code rides in the intent of Copy, which no one else can read.
        val read = listOfNotNull(shown.title, shown.text, shown.subText, shown.publicTitle)
        assertFalse((read + shown.buttons.map { it.label }).any { "482913" in it || "771100" in it || "Secret" in it })
        assertEquals(
            "482913",
            shown.buttons
                .first()
                .tap.code,
        )
    }

    @Test
    fun `a last copy built while locked still has its text`() {
        val last = made(AlertKey.LastCopy("x", 1), body = SECRET_BODY, content = AlertContent.LAST_COPY)

        assertEquals(SECRET_BODY, of(last.posting(), isLocked = true).bigText)
    }

    @Test
    fun `a text of nothing is an empty message, and only no text a picture`() {
        listOf("", "   ", "\n\u200F").forEach {
            assertEquals("<EMPTY>", of(made(body = it)).text)
        }
        val last = made(AlertKey.LastCopy("x", 1), body = "", content = AlertContent.LAST_COPY)
        assertEquals("<EMPTY>", of(last).text)
        assertEquals("<PICTURE>", of(made(body = null)).text)
    }

    @Test
    fun `text is never cut through a character of two halves`() {
        val face = "\uD83D\uDE00"
        listOf("a", "").forEach { start ->
            val shown = of(made(body = start + face.repeat(1_000))).bigText.orEmpty()

            assertTrue(shown.length <= 1_024)
            assertTrue(shown.endsWith(face + "…"))
        }
    }

    @Test
    fun `buttons name the code they copy`() {
        val labels = of(made(codes = codes("1111", "2222"))).buttons.map { it.label }

        assertEquals(listOf("1111", "2222", "<REPLY>"), labels)
    }

    @Test
    fun `two codes alone are spoken as buttons that copy`() {
        val spoken = of(made(codes = codes("1111", "2222"))).buttons.map { it.spoken }

        assertEquals(listOf("<copy 1111>", "<copy 2222>", null), spoken)
    }

    @Test
    fun `one code says that it is copied`() {
        assertEquals("<copy 1111>", of(made(codes = codes("1111"))).buttons.first().label)
    }

    @Test
    fun `two SIMs name the SIM on reply`() {
        val shown = of(made().posting(), sim = ReplySim.Direct(subId = 3, slot = 2))

        assertEquals(listOf("<reply SIM 2>", "<MARK_READ>"), shown.buttons.map { it.label })
    }

    @Test
    fun `a last copy shows its text under app lock, never on the lock screen, and a tap leaves it`() {
        val last = made(AlertKey.LastCopy("x", 1), body = SECRET_BODY, content = AlertContent.LAST_COPY)

        val shown = of(last, locked.copy(hideOnLockScreen = false))

        assertEquals("<LAST_COPY>", shown.title)
        assertEquals(MADE_NUMBER, shown.subText)
        assertEquals(SECRET_BODY, shown.bigText)
        assertEquals(Shade.SECRET, shown.shade)
        assertFalse(shown.autoCancel)
        assertEquals(AlertChannelId.PROBLEMS, shown.channel)
    }

    @Test
    fun `a later piece of a last copy is numbered, and the whole piece is kept`() {
        val piece = "p".repeat(1_000)
        val last = made(AlertKey.LastCopy("x", 3), body = piece, content = AlertContent.LAST_COPY)

        val shown = of(last)

        assertEquals("<only copy, part 3>", shown.title)
        assertEquals(piece, shown.bigText)
    }

    @Test
    fun `a last copy with a code is on the codes channel`() {
        val key = AlertKey.LastCopy("x", 1)
        val last = made(key, codes = codes("1111"), content = AlertContent.LAST_COPY)

        assertEquals(AlertChannelId.CODES, of(last).channel)
    }

    @Test
    fun `a marked message says so, and a code is never marked`() {
        assertEquals("<POSSIBLE_SCAM>", of(made(mark = AlertMark.POSSIBLE_SCAM)).subText)
        assertEquals("<MOVED_TO_SPAM>", of(made(mark = AlertMark.MOVED_TO_SPAM)).subText)
        assertNull(of(made(codes = codes("1111"), mark = AlertMark.POSSIBLE_SCAM)).subText)
    }

    @Test
    fun `the channel is the one picked, and a code always goes on codes`() {
        val picked =
            mapOf(
                AlertChannel.CODES to AlertChannelId.CODES,
                AlertChannel.SPAM to AlertChannelId.SPAM,
                AlertChannel.OFFERS to AlertChannelId.OFFERS,
                AlertChannel.PEOPLE to AlertChannelId.PEOPLE,
                AlertChannel.MONEY to AlertChannelId.MONEY,
                AlertChannel.ORDERS to AlertChannelId.ORDERS,
                AlertChannel.OTHER to AlertChannelId.OTHER,
            )

        picked.forEach { (channel, id) -> assertEquals(id, of(made(channel = channel)).channel) }
        assertEquals(AlertChannelId.CODES, of(made(channel = AlertChannel.OFFERS, codes = codes("1"))).channel)
    }

    @Test
    fun `sound, again and silent follow the posting`() {
        assertEquals(Noise.ONCE, of(made().posting(sound = true)).noise)
        assertEquals(Noise.AGAIN, of(made().posting(sound = true, again = true)).noise)
        assertEquals(Noise.NONE, of(made().posting(sound = false)).noise)
    }

    @Test
    fun `alerts are grouped as the poster says`() {
        assertEquals("g-chat", of(made().posting()).group)
        assertNull(of(made().posting(group = null)).group)
    }

    @Test
    fun `tap and swipe tell the tag and what was heard`() {
        val shown = of(made())

        assertEquals(AlertTap(TapKind.MESSAGE, madeKey().tag, 40), shown.content)
        assertEquals(AlertTap(TapKind.SWIPED, madeKey().tag, 40), shown.swiped)
    }

    @Test
    fun `the header is quiet, has no swipe and tells nothing of a message`() {
        val shown = of(Posting.Header("name", "+910000012345", LIST_DATE, 9))

        assertTrue(shown.isHeader)
        assertEquals("name", shown.group)
        assertNull(shown.swiped)
        assertEquals(TapKind.APP, shown.content.kind)
        assertNull(shown.content.chatKey)
        assertEquals("<HEADER>", shown.title)
        assertTrue(shown.buttons.isEmpty())
    }

    @Test
    fun `the summary counts, and its tap and swipe tell what was heard`() {
        val shown = of(Posting.Summary(4, LIST_DATE, sound = true, stamp = 9, heard = 7))

        assertEquals("<4 more>", shown.title)
        assertEquals("<SUMMARY_TEXT>", shown.text)
        assertEquals(4, shown.number)
        assertEquals(AlertTap(TapKind.APP, SUMMARY_TAG, 7), shown.content)
        assertEquals(AlertTap(TapKind.SWIPED, SUMMARY_TAG, 7), shown.swiped)
    }

    private fun problem(
        kind: ProblemKind,
        isSendSure: Boolean = false,
        chatKey: String? = "chat",
    ) = of(Posting.Problem(AlertKey.Problem(kind, 5), chatKey, 0, 9), isSendSure = isSendSure)

    @Test
    fun `Not sent is said only where it is sure`() {
        assertEquals("<NOT_SENT>", problem(ProblemKind.UNSENT, isSendSure = true).title)
        assertEquals("<NOT_SENT_TEXT>", problem(ProblemKind.UNSENT, isSendSure = true).text)
        assertEquals("<MAYBE_SENT>", problem(ProblemKind.UNSENT).title)
        assertEquals("<MAYBE_SENT_TEXT>", problem(ProblemKind.UNSENT).text)
    }

    @Test
    fun `several that were not sent are one alert that counts them and opens the app`() {
        val shown = problem(ProblemKind.UNSENT_MANY, chatKey = null)

        assertEquals("<20 not sent>", shown.title)
        assertEquals("<NOT_SENT_MANY_TEXT>", shown.text)
        assertEquals(TapKind.APP, shown.content.kind)
    }

    @Test
    fun `every problem has words, is on the problems channel and tells of no message`() {
        ProblemKind.entries.forEach {
            val shown = problem(it)

            assertTrue(it.name, shown.title.startsWith("<"))
            assertEquals(AlertChannelId.PROBLEMS, shown.channel)
            assertTrue(shown.buttons.isEmpty())
            assertEquals(TapKind.SWIPED, shown.swiped?.kind)
            assertNull(shown.whenMs)
        }
    }

    @Test
    fun `a problem of a chat opens it`() {
        listOf(ProblemKind.UNSENT, ProblemKind.CHOOSE_SIM).forEach {
            assertEquals(TapKind.CHAT, problem(it).content.kind)
            assertEquals("chat", problem(it).content.chatKey)
        }
        assertEquals(TapKind.APP, problem(ProblemKind.STORAGE_LOW, chatKey = null).content.kind)
    }

    @Test
    fun `nothing that holds content is printed`() {
        val shown = of(made(body = SECRET_BODY, codes = codes("482913")))
        val printed = "$shown ${shown.buttons} ${shown.content} ${AlertFacts(open, name = "Made Person")}"

        assertFalse("482913" in printed || "Secret" in printed || "Made Person" in printed || MADE_NUMBER in printed)
    }
}
