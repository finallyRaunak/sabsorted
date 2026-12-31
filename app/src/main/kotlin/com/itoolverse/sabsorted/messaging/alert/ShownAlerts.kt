// Android's notifications as the poster sees them.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.parser.AlertChannel

/** The first part of a group header's tag. */
internal const val HEADER_PREFIX = "CHAT:"
internal const val SUMMARY_TAG = "SUMMARY"

private const val USUAL_LIMIT = 50
private const val LOW_LIMIT = 25
private const val FIRST_LOW_API = 29
private const val LAST_LOW_API = 30

/**
 * How many notifications of one app Android keeps on version [api], group headers included. A new one over
 * that is dropped without a word. A phone may keep fewer.
 */
fun alertLimit(api: Int): Int = if (api in FIRST_LOW_API..LAST_LOW_API) LOW_LIMIT else USUAL_LIMIT

/**
 * One notification to post. [sound]: it makes a noise when it appears, and Android keeps quiet for one that
 * replaces another of the same tag; without it, nothing is heard or popped up. [again]: it makes its noise also
 * in place of one with the same tag.
 * [stamp] rises with every change, so that a change Android has not taken can be told from one it has.
 * [heard] is the stamp of the last change that was meant to be heard: what a tap or a swipe is told with, so
 * that a late word is not taken for one about a newer alert.
 */
@Suppress("LongParameterList") // What every notification says of itself.
sealed class Posting(
    val tag: String,
    val group: String?,
    val listDateMs: Long,
    val sound: Boolean,
    val stamp: Long,
    val again: Boolean = false,
    val heard: Long = stamp,
) {
    open val isCode: Boolean get() = false

    override fun toString() = "Posting($tag, sound=$sound)"

    /** The same, to be handed over once more. [again] as above. */
    open fun repost(again: Boolean): Posting = this

    /** The same, without a sound: for one that has made it and may still be there. */
    open fun quiet(): Posting = this

    class Message(
        val alert: NewAlert,
        group: String?,
        sound: Boolean,
        stamp: Long,
        again: Boolean = false,
        heard: Long = stamp,
    ) : Posting(alert.key.tag, group, alert.listDateMs, sound, stamp, again, heard) {
        override val isCode get() = alert.kind() == Kind.CODE

        override fun repost(again: Boolean) = Message(alert, group, sound, stamp, again, heard)

        override fun quiet() = Message(alert, group, sound = false, stamp = stamp, heard = heard)
    }

    /** The header of one chat's group. Android shows it in place of the group's alerts when they are folded. */
    class Header(
        group: String,
        val chatKey: String,
        listDateMs: Long,
        stamp: Long,
    ) : Posting(HEADER_PREFIX + group, group, listDateMs, false, stamp)

    class Summary(
        val count: Int,
        listDateMs: Long,
        sound: Boolean,
        stamp: Long,
        again: Boolean = false,
        heard: Long = stamp,
    ) : Posting(SUMMARY_TAG, null, listDateMs, sound, stamp, again, heard)

    class Problem(
        val key: AlertKey.Problem,
        val chatKey: String?,
        listDateMs: Long,
        stamp: Long,
        sound: Boolean = true,
    ) : Posting(key.tag, null, listDateMs, sound, stamp)
}

/** One of the app's notifications as Android lists it. [tag] is null for one that is not ours. */
@Suppress("LongParameterList") // What is read back of a listed notification.
class Shown(
    val tag: String?,
    val group: String?,
    val postedAt: Long,
    val isCode: Boolean,
    val listDateMs: Long,
    val stamp: Long,
    val heard: Long,
)

/** What a notification looks like, and on which channel it goes. */
interface AlertBuilder<out T> {
    /** Makes sure the channel is there. */
    fun channelOf(posting: Posting): String

    /** The same for the channel of a message's alert. */
    fun channelOf(channel: AlertChannel): String

    fun build(posting: Posting): T
}

/** Calls may throw. */
interface ShownAlerts {
    /** Whether the phone lets this be shown at all. */
    fun allowed(posting: Posting): Boolean

    /** An alert on [channel] makes a sound: alerts are allowed at all, and the channel is on and has one. */
    fun sounds(channel: AlertChannel): Boolean

    /** Android takes it in its own time, or drops it. */
    fun post(posting: Posting)

    fun cancel(tag: String)

    /** Everything of the app's that Android lists, Android's own group header included. */
    fun list(): List<Shown>
}
