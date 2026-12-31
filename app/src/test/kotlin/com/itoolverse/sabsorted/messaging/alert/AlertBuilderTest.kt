package com.itoolverse.sabsorted.messaging.alert

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.os.Bundle
import android.os.Parcel
import android.text.Spanned
import android.text.style.TtsSpan
import androidx.test.core.app.ApplicationProvider
import com.itoolverse.sabsorted.messaging.fake.FakeAlertIntents
import com.itoolverse.sabsorted.messaging.fake.FakeAlertWords
import com.itoolverse.sabsorted.messaging.fake.LIST_DATE
import com.itoolverse.sabsorted.messaging.fake.MADE_NUMBER
import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import com.itoolverse.sabsorted.messaging.fake.posting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AlertBuilderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val intents = FakeAlertIntents(context)
    private var privacy = AlertPrivacy()
    private var sim: ReplySim = ReplySim.Direct()
    private var wordsFail = false
    private var iconFails = false
    private var privacyFails = false
    private var isLocked = false
    private var lockFails = false
    private val told = mutableListOf<NewAlert>()
    private val order = mutableListOf<String>()
    private val asked = mutableListOf<String>()
    private val dropped = mutableListOf<String>()
    private val words = FakeAlertWords()

    private val replySims =
        object : ReplySims {
            override fun of(alert: NewAlert) = sim.also { asked.add(alert.key.tag) }

            override fun drop(tag: String) {
                dropped.add(tag)
            }
        }

    private val builder =
        AndroidAlertBuilder(
            context = context,
            texts =
                AlertTexts(
                    object : AlertWords by words {
                        override fun word(word: Word) = words.word(word).also { check(!wordsFail) }
                    },
                ),
            intents = intents,
            sources =
                AlertSources(
                    privacy = { privacy.also { check(!privacyFails) } },
                    replySims = replySims,
                    lock = { isLocked.also { order.add("lock read") }.also { check(!lockFails) } },
                    built = { told.add(it).also { order.add("told") } },
                ),
            icon = { if (iconFails) error("no icon") else android.R.drawable.ic_dialog_info },
        )

    private fun build(alert: NewAlert) = builder.build(alert.posting())

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()

    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    private fun Notification.labels() = actions.orEmpty().map { it.title.toString() }

    // Every text another app with notification access could read.
    private fun Notification.readable(): String {
        fun read(bundle: Bundle): List<String> =
            bundle.keySet().map {
                @Suppress("DEPRECATION") // To read whatever is there.
                val value = bundle.get(it)
                if (value is Bundle) read(value).joinToString() else (value as? Array<*>)?.joinToString() ?: "$value"
            }
        val own = read(extras) + labels() + listOfNotNull(tickerText, group)
        return (own + listOfNotNull(publicVersion?.readable())).joinToString()
    }

    private fun Notification.isSilenced() =
        groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY && group != null && flags and SUMMARY == 0

    @Test
    fun `the description lands in the notification`() {
        val shown = build(made(body = "See you at six"))

        assertEquals("people", shown.channelId)
        assertEquals(MADE_NUMBER, shown.title())
        assertEquals("See you at six", shown.text())
        assertEquals("See you at six", shown.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertEquals(Notification.CATEGORY_MESSAGE, shown.category)
        assertEquals("g-chat", shown.group)
        assertEquals(LIST_DATE, shown.`when`)
        assertNull(shown.fullScreenIntent)
        assertFalse(shown.allowSystemGeneratedContextualActions)
        assertEquals(Notification.FLAG_AUTO_CANCEL, shown.flags and Notification.FLAG_AUTO_CANCEL)
    }

    @Test
    fun `tap, swipe and buttons carry the tag and what was heard`() {
        val shown = build(made(codes = codes("1111")))

        assertEquals(AlertTap(TapKind.MESSAGE, madeKey().tag, 40), intents.tapOf(shown.contentIntent))
        assertEquals(AlertTap(TapKind.SWIPED, madeKey().tag, 40), intents.tapOf(shown.deleteIntent))
        val taps = shown.actions.map { intents.tapOf(it.actionIntent)!! }
        assertEquals(listOf(TapKind.COPY, TapKind.REPLY, TapKind.MARK_READ), taps.map { it.kind })
        assertEquals(List(3) { madeKey().tag to 40L }, taps.map { it.tag to it.heard })
        assertEquals("1111", taps.first().code)
    }

    @Test
    fun `reply takes the answer in the alert, and copy asks a locked phone to unlock`() {
        val shown = build(made(codes = codes("1111")))

        val (copy, reply) = shown.actions.toList()
        assertEquals(REPLY_TEXT, reply.remoteInputs.single().resultKey)
        assertFalse(reply.allowGeneratedReplies)
        assertNull(copy.remoteInputs)
        assertTrue(copy.isAuthenticationRequired)
        assertFalse(reply.isAuthenticationRequired)
    }

    @Test
    fun `reply that opens the chat takes no answer in the alert`() {
        sim = ReplySim.OpenChat

        val reply = build(made()).actions.first()

        assertNull(reply.remoteInputs)
    }

    @Test
    fun `the public version holds the sender and nothing else`() {
        val shown = build(made(body = "Secret words 482913", codes = codes("482913")))

        assertEquals(Notification.VISIBILITY_PRIVATE, shown.visibility)
        val public = shown.publicVersion!!
        assertEquals(MADE_NUMBER, public.title())
        assertNull(public.text())
        assertNull(public.actions)
        assertFalse("482913" in public.readable() || "Secret" in public.readable())
    }

    @Test
    fun `under app lock no other app can read the text or the code`() {
        privacy = AlertPrivacy(appLock = true)

        val shown = build(made(body = "Secret words 482913", codes = codes("482913")))

        assertFalse("482913" in shown.readable() || "Secret" in shown.readable())
        assertTrue(shown.actions.mapNotNull { intents.tapOf(it.actionIntent) }.none { it.code != null })
        assertEquals(emptyList<String>(), asked)
        assertEquals(listOf(madeKey().tag), dropped)
    }

    @Test
    fun `privacy that cannot be read hides as app lock does`() {
        privacyFails = true

        val shown = build(made(body = "Secret words"))

        assertFalse("Secret" in shown.readable())
    }

    @Test
    fun `nothing that can be read on a locked phone holds the text or the code`() {
        isLocked = true

        val shown = build(made(body = "Secret words 482913", codes = codes("482913", "771100")))

        assertFalse("482913" in shown.readable() || "771100" in shown.readable() || "Secret" in shown.readable())
        assertTrue(shown.actions.first().isAuthenticationRequired)
        assertEquals("482913", intents.tapOf(shown.actions.first().actionIntent)?.code)
    }

    @Test
    fun `a phone that cannot say whether it is locked counts as locked`() {
        lockFails = true

        assertFalse("Secret" in build(made(body = "Secret words")).readable())
    }

    @Test
    fun `the next build of an unlocked phone shows the text again`() {
        isLocked = true
        build(made(body = "Secret words"))
        isLocked = false

        assertEquals("Secret words", build(made(body = "Secret words")).text())
    }

    @Test
    fun `the label of a code says what the button does`() {
        val (first, second) = build(made(codes = codes("1111", "2222"))).actions.toList()

        assertEquals(listOf("1111", "2222"), listOf(first, second).map { it.title.toString() })
        val spoken = (first.title as Spanned).getSpans(0, first.title.length, TtsSpan::class.java).single()
        assertEquals("<copy 1111>", spoken.args.getString(TtsSpan.ARG_TEXT))
    }

    // A screen that goes off between the two must find the alert already told of.
    @Test
    fun `a message is told of before the lock is read`() {
        build(made())

        assertEquals(listOf("told", "lock read"), order.take(2))
    }

    @Test
    fun `the last copy in a plain alert is cleaned like any other`() {
        wordsFail = true

        val shown = build(made(AlertKey.LastCopy("x", 1), body = "Pay\u202E me", content = AlertContent.LAST_COPY))

        assertEquals("Pay me", shown.text())
    }

    @Test
    fun `under app lock no SIM is asked for`() {
        privacy = AlertPrivacy(appLock = true)

        build(made())

        assertEquals(0, asked.size)
    }

    @Test
    fun `every message built is told of`() {
        val alert = made()

        build(alert)

        assertEquals(listOf(alert), told)
    }

    @Test
    fun `the SIM is asked only where there is a reply to name it on`() {
        build(made())
        build(made(madeKey(2), sender = "AX-MADEBK-S"))

        assertEquals(listOf(madeKey().tag), asked)
        assertEquals(listOf(madeKey(2).tag), dropped)
    }

    @Test
    fun `a sounding alert sounds once, again where asked, and a silent one not at all`() {
        val once = builder.build(made().posting(sound = true))
        val again = builder.build(made().posting(sound = true, again = true))
        val silent = builder.build(made().posting(sound = false))
        val alone = builder.build(made().posting(sound = false, group = null))

        assertEquals(ONCE, once.flags and ONCE)
        assertEquals(0, again.flags and ONCE)
        assertFalse(once.isSilenced() || again.isSilenced())
        assertTrue(silent.isSilenced() && alone.isSilenced())
        assertEquals("g-chat", silent.group)
    }

    @Test
    fun `two silent alerts of no chat do not fall into one group`() {
        val first = builder.build(made(madeKey(1)).posting(sound = false, group = null))
        val second = builder.build(made(madeKey(2)).posting(sound = false, group = null))

        assertTrue(first.group != second.group)
    }

    @Test
    fun `the header is the group's summary, leaves the sound to the alerts and has no swipe`() {
        val header = builder.build(Posting.Header("g-chat", "+910000012345", LIST_DATE, 9))

        assertEquals("g-chat", header.group)
        assertEquals(SUMMARY, header.flags and SUMMARY)
        assertEquals(Notification.GROUP_ALERT_CHILDREN, header.groupAlertBehavior)
        assertNull(header.deleteIntent)
        assertNotNull(header.contentIntent)
    }

    @Test
    fun `a last copy is never on the lock screen and stays after a tap`() {
        val last = made(AlertKey.LastCopy("x", 1), body = "Only words", content = AlertContent.LAST_COPY)

        val shown = build(last)

        assertEquals(Notification.VISIBILITY_SECRET, shown.visibility)
        assertEquals(0, shown.flags and Notification.FLAG_AUTO_CANCEL)
        assertEquals("problems", shown.channelId)
        assertEquals("Only words", shown.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
    }

    @Test
    fun `a very long message stays small enough to be posted`() {
        val shown = build(made(sender = "s".repeat(100_000), body = "b".repeat(1_000_000), codes = codes("1")))

        val parcel = Parcel.obtain()
        shown.writeToParcel(parcel, 0)

        assertTrue("${parcel.dataSize()}", parcel.dataSize() < 40_000)
        parcel.recycle()
    }

    private fun assertPlain(
        shown: Notification,
        channel: String = "codes",
    ) {
        assertEquals(channel, shown.channelId)
        assertNotNull(shown.smallIcon)
        assertNotNull(manager.getNotificationChannel(channel))
        assertEquals(ONCE, shown.flags and ONCE)
        assertEquals("g-chat", shown.group)
        assertFalse(shown.isSilenced())
        assertNull(shown.fullScreenIntent)
    }

    @Test
    fun `words that throw leave a plain alert with the same channel, sound and intents`() {
        wordsFail = true

        val shown = build(made(body = "Secret words", codes = codes("1111"), content = AlertContent.UNREADABLE))

        assertPlain(shown)
        assertEquals(TapKind.MESSAGE, intents.tapOf(shown.contentIntent)?.kind)
        assertEquals(TapKind.SWIPED, intents.tapOf(shown.deleteIntent)?.kind)
    }

    @Test
    fun `an icon that throws leaves a plain alert with the words as they were to be`() {
        iconFails = true
        privacy = AlertPrivacy(appLock = true)

        val shown = build(made(body = "Secret words", codes = codes("1111")))

        assertPlain(shown)
        assertEquals(MADE_NUMBER, shown.title())
        assertFalse("Secret" in shown.readable() || "1111" in shown.readable())
    }

    @Test
    fun `intents that throw do not lose the alert`() {
        intents.fails = true

        val shown = build(made(codes = codes("1111")))

        assertPlain(shown)
    }

    @Test
    fun `a plain last copy still carries its text, hidden on the lock screen`() {
        wordsFail = true
        val last = made(AlertKey.LastCopy("x", 1), body = "Only words", content = AlertContent.LAST_COPY)

        val shown = builder.build(last.posting())

        assertEquals("Only words", shown.text())
        assertEquals(Notification.VISIBILITY_SECRET, shown.visibility)
        assertEquals(0, shown.flags and Notification.FLAG_AUTO_CANCEL)
    }

    @Test
    fun `a plain alert has the sender, and the text where nothing hides it`() {
        iconFails = true
        wordsFail = true

        val shown = build(made(body = "See\u202E you", content = AlertContent.UNREADABLE))

        assertEquals(MADE_NUMBER, shown.title())
        assertEquals("See you", shown.text())
        assertEquals(Notification.VISIBILITY_PRIVATE, shown.visibility)
        assertNull(shown.publicVersion)
    }

    @Test
    fun `a plain alert has no text under app lock or on a locked phone`() {
        wordsFail = true

        privacy = AlertPrivacy(appLock = true)
        val underAppLock = build(made(body = "Secret words"))
        privacy = AlertPrivacy()
        isLocked = true
        val onLocked = build(made(body = "Secret words"))

        listOf(underAppLock, onLocked).forEach {
            assertEquals(MADE_NUMBER, it.title())
            assertFalse("Secret" in it.readable())
        }
    }

    @Test
    fun `a plain silent alert is silent`() {
        wordsFail = true

        val shown = builder.build(made().posting(sound = false, group = null))

        assertTrue(shown.isSilenced())
    }

    @Test
    fun `asking for the channel makes it, and a code's is the codes channel`() {
        assertNull(manager.getNotificationChannel("codes"))

        assertEquals("codes", builder.channelOf(made(codes = codes("1")).posting()))

        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel("codes").importance)
    }

    @Test
    fun `there are eight channels, offers and spam silent, other messages with a sound`() {
        AlertChannels(context).ensureAll()

        val made = manager.notificationChannels.associateBy(NotificationChannel::getId)
        assertEquals(AlertChannelId.entries.map { it.id }.toSet(), made.keys)
        listOf("offers", "spam").forEach {
            assertTrue(made.getValue(it).importance < NotificationManager.IMPORTANCE_DEFAULT)
        }
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, made.getValue("other").importance)
        assertNotNull(made.getValue("other").sound)
        assertTrue(made.values.all { it.name.isNotBlank() && !it.description.isNullOrBlank() })
    }

    @Test
    fun `names that cannot be read do not keep the channels from being made`() {
        val broken =
            object : ContextWrapper(context) {
                override fun getResources(): Resources = error("no resources")
            }

        AlertChannels(broken).ensureAll()

        assertEquals(AlertChannelId.entries.size, manager.notificationChannels.size)
    }

    @Test
    fun `a change of language renames the channels`() {
        val channels = AlertChannels(context)
        channels.ensureAll()
        val english = manager.getNotificationChannel("codes").name.toString()

        RuntimeEnvironment.setQualifiers("+hi")
        channels.ensureAll()

        assertEquals("Codes", english)
        assertEquals("कोड", manager.getNotificationChannel("codes").name.toString())
    }

    private companion object {
        const val ONCE = Notification.FLAG_ONLY_ALERT_ONCE
        const val SUMMARY = Notification.FLAG_GROUP_SUMMARY
    }
}
