// What the person and the network did, which the laws are held against.

package com.itoolverse.sabsorted.messaging.sequence

internal val SENDERS = listOf("+910000000001", "+910000000002", "+910000000003")

/** The key of the chat with a number, and of its sender on a list. */
internal fun keyOf(sender: String) = "PHONE_NUMBER:$sender"

/** A rule about a sender that the person can make and lift. */
internal enum class Mark { BLOCKED, MUTED, TRUSTED, SPAM }

/** What one arrival may rest on for staying quiet: the rules in force, or on their way, while it arrived. */
internal open class Excused {
    /** Deleted for good, due by the limit, or deleted by another app. */
    var isGone = false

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

    /** A held code whose sender was quiet when the store worked again. */
    var isQuietedWhileHeld = false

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

    /** Its message was deleted for good. */
    var isGone = false

    /** The process ran the tap to its end. */
    var isDone = false
    var deaths = 0

    /** The process that was tapped in. */
    var tappedIn: Any? = null

    /** How long has passed since the tap, and how long of its end user.db has not been to be had. */
    var sinceMs = 0L
    var blindSpellMs = 0L

    /** One spell reached the whole time the app tries for: it may stay "Sending" until a start. */
    var isGivenUp = false
    var wasBlind = false
    var clearAfterMs = 0L

    /** Its undo time was on. */
    var isUndo = false

    /** The person left while it waited for its undo time: it is not to go by itself. */
    var isLeft = false

    /** The process ended with this inline reply back in the draft and still open: see [isKnownDouble]. */
    var isCutAfterGiveBack = false

    /** How often it had gone when a success of it reached a "Try again": it is not to go again. */
    var goneAt: Int? = null
    var goneIn: Any? = null

    /** The person wrote over the box it had come back to. */
    var isOverwritten = false
}

internal class Model {
    var made = 0

    /** Copies another app wrote of a message, by its words. */
    val twins = mutableMapOf<String, Int>()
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

    /** Those of [counted] that were counted while the tray was full. */
    val countedFull = mutableSetOf<String>()

    /** Picture calls to Android that were answered. */
    val answeredFetches = mutableSetOf<Int>()
    var deaths = 0

    /** What Android will give again to the next process. */
    var redeliver: (() -> Unit)? = null

    /** How often the process had ended when the newest rule was saved, by "mark sender". */
    val savedAtDeath = mutableMapOf<String, Int>()
}
