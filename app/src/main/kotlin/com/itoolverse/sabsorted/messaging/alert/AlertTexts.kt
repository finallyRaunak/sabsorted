package com.itoolverse.sabsorted.messaging.alert

/** Everything an alert says that does not come from the message. */
enum class Word {
    UNKNOWN_SENDER,
    NEW_MESSAGE,
    PICTURE,
    PICTURE_WAITING,
    UNREADABLE,
    UNREADABLE_PICTURE,
    NOT_KEPT_UNREADABLE,
    NOT_KEPT_PICTURE,
    LAST_COPY,
    POSSIBLE_SCAM,
    MOVED_TO_SPAM,
    COPY_CODE,
    REPLY,
    MARK_READ,
    SUMMARY_TEXT,
    HEADER,
    NOT_SENT,
    NOT_SENT_TEXT,
    NOT_SENT_MANY_TEXT,
    MAYBE_SENT,
    MAYBE_SENT_TEXT,
    CHOOSE_SIM,
    CHOOSE_SIM_TEXT,
    STORAGE_REFUSED,
    STORAGE_LOW,
    STORAGE_LOW_TEXT,
    ROLE_LOST,
    BACKUP_FAILED,
    BACKUP_FAILED_TEXT,
    BACKUP_PAUSED,
    BACKUP_PAUSED_TEXT,
    BACKUP_OLD,
    BACKUP_OLD_TEXT,
    BACKUP_SMALLER,
    BACKUP_SMALLER_TEXT,
    REPLY_LOST,
    EMPTY,
}

interface AlertWords {
    fun word(word: Word): String

    fun copy(code: String): String

    fun replySim(slot: Int): String

    fun summary(count: Int): String

    fun notSentCount(count: Int): String

    fun lastCopyPart(part: Int): String
}

/** What is known, without asking anyone, when an alert is built. */
data class AlertFacts(
    val privacy: AlertPrivacy,
    val sim: ReplySim = ReplySim.NotYet,
    /** The contact's name, if it is known already. */
    val name: String? = null,
    /** Whether an unsent message is surely not sent. */
    val isSendSure: Boolean = false,
    /** The app's reduced state. */
    val isReduced: Boolean = false,
    val isLocked: Boolean = false,
) {
    override fun toString() = "AlertFacts(content hidden)"
}

private fun AlertWords.lastCopyTitle(key: AlertKey): String {
    val piece = (key as? AlertKey.LastCopy)?.piece ?: 1
    return if (piece > 1) lastCopyPart(piece) else word(Word.LAST_COPY)
}

// What stands where there is no text to show.
private fun AlertWords.standIn(
    alert: NewAlert,
    isHidden: Boolean,
): String =
    word(
        when (alert.content) {
            AlertContent.PICTURE_WAITING -> {
                Word.PICTURE_WAITING
            }

            AlertContent.UNREADABLE -> {
                Word.UNREADABLE
            }

            AlertContent.UNREADABLE_PICTURE -> {
                Word.UNREADABLE_PICTURE
            }

            AlertContent.NOT_KEPT_UNREADABLE -> {
                Word.NOT_KEPT_UNREADABLE
            }

            AlertContent.NOT_KEPT_PICTURE -> {
                Word.NOT_KEPT_PICTURE
            }

            AlertContent.TEXT, AlertContent.LAST_COPY -> {
                when {
                    isHidden -> Word.NEW_MESSAGE
                    alert.body == null -> Word.PICTURE
                    else -> Word.EMPTY
                }
            }
        },
    )

private fun AlertWords.mark(alert: NewAlert): String? =
    when {
        alert.isOfCode || alert.mark == AlertMark.NONE -> null
        alert.mark == AlertMark.POSSIBLE_SCAM -> word(Word.POSSIBLE_SCAM)
        else -> word(Word.MOVED_TO_SPAM)
    }

/** Text, codes and their number are not told: under app lock, or built on a locked phone where that hides. */
internal fun AlertFacts.isContentHidden(alert: NewAlert): Boolean =
    alert.content != AlertContent.LAST_COPY && (privacy.appLock || (isLocked && privacy.hideOnLockScreen))

/** Turns what the poster asks for into what the notification says, holds and does. */
class AlertTexts(
    private val words: AlertWords,
    private val unsentCount: () -> Int = { 0 },
) {
    fun describe(
        posting: Posting,
        facts: AlertFacts,
    ): AlertDescription =
        when (posting) {
            is Posting.Message -> message(posting, facts)
            is Posting.Header -> header(posting)
            is Posting.Summary -> summary(posting)
            is Posting.Problem -> problem(posting, facts)
        }

    private fun message(
        posting: Posting.Message,
        facts: AlertFacts,
    ): AlertDescription {
        val alert = posting.alert
        val isLastCopy = alert.content == AlertContent.LAST_COPY
        val isHidden = facts.isContentHidden(alert)
        val sender =
            shown(facts.name, NAME_CHARS) ?: shown(alert.sender, NAME_CHARS) ?: words.word(Word.UNKNOWN_SENDER)
        val body = if (isHidden) null else shown(alert.body, BODY_CHARS, keepLines = true)
        // Never public: with nothing hidden by us, what the phone's own setting says still holds.
        val shade = if (isLastCopy) Shade.SECRET else Shade.PRIVATE
        val hasPublic = isLastCopy || facts.privacy.appLock || facts.privacy.hideOnLockScreen
        val taps = AlertButtons.of(posting, facts)
        val codeCount = taps.count { it.kind == TapKind.COPY }
        return AlertDescription(
            channel = channelFor(posting),
            title = if (isLastCopy) words.lastCopyTitle(alert.key) else sender,
            text = body ?: words.standIn(alert, isHidden),
            bigText = body,
            subText = if (isLastCopy) sender else words.mark(alert),
            shade = shade,
            publicTitle = sender.takeIf { hasPublic },
            noise = noise(posting),
            group = posting.group,
            isHeader = false,
            // Nothing but a swipe takes the only copy away.
            autoCancel = !isLastCopy,
            content = AlertTap(TapKind.MESSAGE, posting.tag, posting.heard),
            swiped = swiped(posting),
            buttons = taps.map { button(it, codeCount, isHidden) },
            whenMs = posting.listDateMs.takeIf { it > 0 },
            number = 0,
            isProblem = false,
        )
    }

    // One code says what is done with it. Two stand alone, as there is room for no more, and are spoken in full.
    private fun button(
        tap: AlertTap,
        codeCount: Int,
        isHidden: Boolean,
    ): AlertButton {
        val code = tap.code?.takeUnless { isHidden }
        return when {
            tap.kind == TapKind.MARK_READ -> AlertButton(words.word(Word.MARK_READ), tap)
            tap.kind != TapKind.COPY -> AlertButton(tap.slot?.let(words::replySim) ?: words.word(Word.REPLY), tap)
            code == null -> AlertButton(words.word(Word.COPY_CODE), tap)
            codeCount == 1 -> AlertButton(words.copy(code), tap)
            else -> AlertButton(code, tap, spoken = words.copy(code))
        }
    }

    private fun header(posting: Posting.Header) =
        plain(
            posting,
            title = words.word(Word.HEADER),
            text = null,
            content = AlertTap(TapKind.APP, posting.tag, posting.heard),
            isHeader = true,
        )

    private fun summary(posting: Posting.Summary) =
        plain(
            posting,
            title = words.summary(posting.count),
            text = words.word(Word.SUMMARY_TEXT),
            content = AlertTap(TapKind.APP, posting.tag, posting.heard),
            number = posting.count,
        )

    private fun problem(
        posting: Posting.Problem,
        facts: AlertFacts,
    ): AlertDescription {
        val (title, text) = wordsOf(posting.key.kind, facts.isSendSure)
        val kind = if (posting.chatKey == null) TapKind.APP else TapKind.CHAT
        return plain(
            posting,
            title = title?.let(words::word) ?: words.notSentCount(unsentCount()),
            text = text?.let(words::word),
            content = AlertTap(kind, posting.tag, posting.heard, chatKey = posting.chatKey),
            isProblem = true,
        )
    }

    // An alert that tells of no message.
    @Suppress("LongParameterList") // What differs between the three.
    private fun plain(
        posting: Posting,
        title: String,
        text: String?,
        content: AlertTap,
        isHeader: Boolean = false,
        isProblem: Boolean = false,
        number: Int = 0,
    ) = AlertDescription(
        channel = channelFor(posting),
        title = title,
        text = text,
        bigText = text,
        subText = null,
        shade = Shade.PUBLIC,
        publicTitle = null,
        noise = noise(posting),
        group = posting.group,
        isHeader = isHeader,
        autoCancel = !isHeader,
        content = content,
        // A group's header goes with its last alert, each of which has a swipe of its own.
        swiped = if (isHeader) null else swiped(posting),
        buttons = emptyList(),
        whenMs = posting.listDateMs.takeIf { it > 0 },
        number = number,
        isProblem = isProblem,
    )

    private fun swiped(posting: Posting) = AlertTap(TapKind.SWIPED, posting.tag, posting.heard)

    private fun noise(posting: Posting) =
        when {
            !posting.sound -> Noise.NONE
            posting.again -> Noise.AGAIN
            else -> Noise.ONCE
        }
}

// The title and the text. Only the alert that counts has no word for a title.
@Suppress("CyclomaticComplexMethod") // One line for each problem.
private fun wordsOf(
    problem: ProblemKind,
    isSendSure: Boolean,
): Pair<Word?, Word?> =
    when (problem) {
        ProblemKind.UNSENT -> {
            if (isSendSure) {
                Word.NOT_SENT to Word.NOT_SENT_TEXT
            } else {
                Word.MAYBE_SENT to Word.MAYBE_SENT_TEXT
            }
        }

        ProblemKind.CHOOSE_SIM -> {
            Word.CHOOSE_SIM to Word.CHOOSE_SIM_TEXT
        }

        ProblemKind.STORAGE_REFUSED -> {
            Word.STORAGE_REFUSED to null
        }

        ProblemKind.STORAGE_LOW -> {
            Word.STORAGE_LOW to Word.STORAGE_LOW_TEXT
        }

        ProblemKind.ROLE_LOST -> {
            Word.ROLE_LOST to null
        }

        ProblemKind.BACKUP_FAILED -> {
            Word.BACKUP_FAILED to Word.BACKUP_FAILED_TEXT
        }

        ProblemKind.BACKUP_PAUSED -> {
            Word.BACKUP_PAUSED to Word.BACKUP_PAUSED_TEXT
        }

        ProblemKind.BACKUP_OLD -> {
            Word.BACKUP_OLD to Word.BACKUP_OLD_TEXT
        }

        ProblemKind.BACKUP_SMALLER -> {
            Word.BACKUP_SMALLER to Word.BACKUP_SMALLER_TEXT
        }

        ProblemKind.REPLY_LOST -> {
            Word.REPLY_LOST to null
        }

        ProblemKind.UNSENT_MANY -> {
            null to Word.NOT_SENT_MANY_TEXT
        }
    }
