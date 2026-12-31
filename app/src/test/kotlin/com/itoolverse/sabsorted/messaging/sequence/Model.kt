// What the person and the network did, which the laws are held against.

package com.itoolverse.sabsorted.messaging.sequence

internal val SENDERS = listOf("+910000000001", "+910000000002", "+910000000003")

/** The key of the chat with a number, and of its sender on a list. */
internal fun keyOf(sender: String) = "PHONE_NUMBER:$sender"

/** One SMS the network gave this phone while the app had the role. */
internal class Arrived(
    val n: Int,
    val sender: String,
    val body: String,
    val sentAt: Long,
    val parts: List<String>,
    val isCode: Boolean,
) {
    var toDeliver = true
    var toAnnounce = true

    /** One announcement ran to its end: from here on the message may not be lost. */
    var isTaken = false

    /** Blocked when it arrived, by a save that the alerts had; muted then. */
    var mustBeSilent = false
    var deaths = 0
    var deliveredAt = 0L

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
) {
    var isTaken = false
    var mustBeSilent = false

    /** The network answered that it no longer gives the picture, or gave it. */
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

    /** How often a database had been made to fail or wait by the time of the tap. */
    var troublesAtTap = 0

    /** The person wrote over the box it had come back to. */
    var isOverwritten = false
}

internal class Model {
    var made = 0
    val sms = mutableListOf<Arrived>()
    val notices = mutableListOf<Noticed>()
    val taps = mutableListOf<Tapped>()

    /** Senders whose block or mute was saved, and not lifted since. */
    val blocked = mutableSetOf<String>()
    val muted = mutableSetOf<String>()
    val everBlocked = mutableSetOf<String>()
    val everMuted = mutableSetOf<String>()

    /** Tags that a summary has counted. */
    val counted = mutableSetOf<String>()

    /** Picture calls to Android that were answered. */
    val answeredFetches = mutableSetOf<Int>()
    var deaths = 0
    var troubles = 0

    /** What Android will give again to the next process. */
    var redeliver: (() -> Unit)? = null

    /** How often the process had ended when the newest block or mute was saved, per list and sender. */
    val savedAtDeath = mutableMapOf<String, Int>()
}
