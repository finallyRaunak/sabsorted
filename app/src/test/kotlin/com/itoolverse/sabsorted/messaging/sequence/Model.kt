// What the person and the network did, which the laws are held against.

package com.itoolverse.sabsorted.messaging.sequence

internal val SENDERS = listOf("+910000000001", "+910000000002", "+910000000003")

/** The key of the chat with a number, and of its sender on a list. */
internal fun keyOf(sender: String) = "PHONE_NUMBER:$sender"

/** A rule about a sender that the person can make and lift. */
internal enum class Mark { BLOCKED, MUTED, TRUSTED, SPAM }

/** What one arrival may rest on for staying quiet: the rules in force, or on their way, while it arrived. */
internal open class Excused {
    var mayBeBlocked = false

    /** Muted or marked as spam: excuses all but a code. */
    var mayBeQuiet = false
}

/** One SMS the network gave this phone while the app had the role. */
internal class Arrived(
    val n: Int,
    val sender: String,
    val body: String,
    val sentAt: Long,
    val parts: List<String>,
    val isCode: Boolean,
) : Excused() {
    var toDeliver = true
    var toAnnounce = true

    /** One announcement ran to its end: from here on the message may not be lost. */
    var isTaken = false

    /** Blocked when it arrived, by a save that the alerts had; muted then. */
    var mustBeSilent = false
    var deaths = 0
    var deliveredAt = 0L

    /** The tags of held files that were seen with these words: a summary may have counted it under one. */
    val heldTags = mutableSetOf<String>()

    /** Android always announces to the SMS app first; run the other way round, a second row is allowed. */
    var isReversed = false

    /** The store refused a write at some time while it was not yet in a row. */
    var wasRefused = false
}

internal class Noticed(
    val n: Int,
    val sender: String,
    val transactionId: String,
    val bytes: ByteArray,
) : Excused() {
    var isTaken = false
    var mustBeSilent = false

    /** The network answered that it no longer gives the picture, which leaves the notice to the person. */
    var isRefused = false

    /** A good answer put the picture there to be written. */
    var isGiven = false

    /** The tags an alert of it can have: of each row and held file that was seen with it. */
    val tags = mutableSetOf<String>()
}

internal enum class Way { BOX, PICTURE, REPLY, CALL }

/** One thing the person wrote and tapped to send. */
internal class Tapped(
    val text: String,
    val way: Way,
    val chat: String,
) {
    /** Tries again that the person asked for. */
    var retries = 0

    /** The process ran the tap to its end. */
    var isDone = false
    var deaths = 0

    /** The process that was tapped in. */
    var tappedIn: Any? = null

    /** How long passed since the tap while user.db was not to be had, and while it was after such a time. */
    var blindMs = 0L
    var clearAfterMs = 0L

    /** The person wrote over the box it had come back to. */
    var isOverwritten = false
}

internal class Model {
    var made = 0
    val sms = mutableListOf<Arrived>()
    val notices = mutableListOf<Noticed>()
    val taps = mutableListOf<Tapped>()

    /** Senders whose rule was saved, and not lifted since. */
    val saved = Mark.entries.associateWith { mutableSetOf<String>() }

    /** Also those being saved or lifted: from the tap that makes a rule until a lift of it is done. */
    val maybe = Mark.entries.associateWith { mutableSetOf<String>() }

    /** "mark sender" for rules that a completed start with user.db readable has had since they were saved. */
    val sure = mutableSetOf<String>()

    /** Tags that a summary has counted. */
    val counted = mutableSetOf<String>()

    /** Picture calls to Android that were answered. */
    val answeredFetches = mutableSetOf<Int>()
    var deaths = 0

    /** What Android will give again to the next process. */
    var redeliver: (() -> Unit)? = null

    /** How often the process had ended when the newest rule was saved, by "mark sender". */
    val savedAtDeath = mutableMapOf<String, Int>()
}
