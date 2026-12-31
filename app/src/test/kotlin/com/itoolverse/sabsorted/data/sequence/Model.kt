// The small types of one model; a copy of a message names what differs.
@file:Suppress("MatchingDeclarationName", "LongParameterList")

// What the model remembers of each message, whatever id it has, and of each act.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.parser.Category
import java.io.File

/** A row as last seen to change, the message that was at its id then, and what could be read of it. */
internal data class SeenRow(
    val exactPrint: String,
    val isAlerted: Boolean,
    val of: Live?,
    val read: StoredMessage?,
)

/** What the person decided on one message, whatever id it has. */
internal class Dec {
    var starred = false
    var category: Category? = null
    var binned = false
    var archivedAt: Long? = null
    var markedAt: Long? = null
    var notSpamAt: Long? = null

    /** An arrival may have brought the chat back since. */
    var mayBeUnarchived = false
}

internal class Uid(
    val number: Int,
    val family: Int,
    val ident: String,
    val full: StoredMessage,
) {
    val dec = Dec()
    private val loose = printsOf(full, OwnNumbers()).fingerprint

    /** Made from one message, or alike enough that a star may follow: the subject and pictures do not count. */
    fun isKinOf(other: Uid) = family == other.family || loose == other.loose

    /** Once hidden by the person in some way: only then may anything of the person's hide it. */
    var everBinned = false
    var timesHidden = 0

    /** Was there with a part unread: what is told by the other parts alone may be another one, documented. */
    var wasUnread = false
    var everArchived = false
    var everMarked = false
    var everStarred = false
    var everCorrected = false

    /** Whether the note was made of all parts; null without a note. */
    var isNoteWhole: Boolean? = null

    /** A part came back since: the note may have taken the print of the whole, also in a pass that ended early. */
    var mayBeNoteWhole = false

    /** The parts that could not be read when the note was made. */
    var unreadThen = emptySet<Int>()

    /** Its id held a message noted with a part unread, which nothing tells from this one: documented. */
    var mayHaveNoteOf = emptyList<Uid>()

    /** A documented limit of unread parts was met: what was decided may be lost or wait. */
    var isLoose = false

    /** Another copy, to the last byte, is or was there. */
    var isTwin = false

    /** The id it was at when last decided, while it never left it. */
    var isAtDecidedPlace = false
    var alerted = false
}

internal class Live(
    val uid: Uid,
    var ref: MessageRef,
    var full: StoredMessage,
) {
    val unread = mutableSetOf<Int>()

    /** A part came back: the index may be without it until the next pass. */
    var isRereadDue = false
    var isLinkDue = false

    /** Changed in a way that the light pass is documented not to see in the index. */
    var isUnindexed = false

    /** An old picture message with other parties: in the chat of its row until the next start. */
    var isOldMoved = false

    fun stored(): StoredMessage =
        full.with(
            ref = ref,
            parts =
                full.parts.map {
                    if (it.index in unread) StoredPart(it.index, it.contentType, null, 0, null) else it
                },
        )
}

@Suppress("LongParameterList")
internal fun StoredMessage.with(
    ref: MessageRef = this.ref,
    box: MessageBox = this.box,
    parties: List<Party> = this.parties,
    body: String = this.body,
    dateMs: Long = this.dateMs,
    dateSentMs: Long? = this.dateSentMs,
    isRead: Boolean = this.isRead,
    threadId: Long? = this.threadId,
    subject: String? = this.subject,
    parts: List<StoredPart> = this.parts,
) = StoredMessage(ref, box, parties, body, dateMs, dateSentMs, isRead, null, threadId, subject, parts, null)

internal class NoFlush : SafeFiles() {
    override fun sync(path: File) = Unit
}

/** Each thing one act set, with how to take it back in the model. */
internal class Taken(
    val undo: Undo,
    val number: Int,
    val steps: List<Back>,
)

internal class Back(
    val keys: List<String>,
    /** Put on again is a later choice, taken off again is none. */
    val isRepeatLater: Boolean = true,
    val revert: () -> Unit,
)
