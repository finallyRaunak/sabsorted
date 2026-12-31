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
    MAYBE_SENT,
    MAYBE_SENT_TEXT,
    CHOOSE_SIM,
    CHOOSE_SIM_TEXT,
    STORAGE_REFUSED,
    STORAGE_LOW,
    STORAGE_LOW_TEXT,
    ROLE_LOST,
    REPLY_LOST,
}

interface AlertWords {
    fun word(word: Word): String

    fun copy(code: String): String

    fun replySim(slot: Int): String

    fun summary(count: Int): String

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
            AlertContent.PICTURE_WAITING -> Word.PICTURE_WAITING
            AlertContent.UNREADABLE -> Word.UNREADABLE
            AlertContent.UNREADABLE_PICTURE -> Word.UNREADABLE_PICTURE
            AlertContent.NOT_KEPT_UNREADABLE -> Word.NOT_KEPT_UNREADABLE
            AlertContent.NOT_KEPT_PICTURE -> Word.NOT_KEPT_PICTURE
            AlertContent.TEXT, AlertContent.LAST_COPY -> if (isHidden) Word.NEW_MESSAGE else Word.PICTURE
        },
    )

private fun AlertWords.mark(alert: NewAlert): String? =
    when {
        alert.isOfCode || alert.mark == AlertMark.NONE -> null
        alert.mark == AlertMark.POSSIBLE_SCAM -> word(Word.POSSIBLE_SCAM)
        else -> word(Word.MOVED_TO_SPAM)
    }

/** Turns what the poster asks for into what the notification says, holds and does. */
class AlertTexts(
    private val words: AlertWords,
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
        val isHidden = facts.privacy.appLock && !isLastCopy
        val sender =
            shown(facts.name, NAME_CHARS) ?: shown(alert.sender, NAME_CHARS) ?: words.word(Word.UNKNOWN_SENDER)
        val body = if (isHidden) null else shown(alert.body, BODY_CHARS, keepLines = true)
        val shade =
            when {
                isLastCopy -> Shade.SECRET
                facts.privacy.appLock || facts.privacy.hideOnLockScreen -> Shade.PRIVATE
                else -> Shade.PUBLIC
            }
        return AlertDescription(
            channel = channelFor(posting),
            title = if (isLastCopy) words.lastCopyTitle(alert.key) else sender,
            text = body ?: words.standIn(alert, isHidden),
            bigText = body,
            subText = if (isLastCopy) sender else words.mark(alert),
            shade = shade,
            publicTitle = sender.takeIf { shade != Shade.PUBLIC },
            noise = noise(posting),
            group = posting.group,
            isHeader = false,
            // Nothing but a swipe takes the only copy away.
            autoCancel = !isLastCopy,
            content = AlertTap(TapKind.MESSAGE, posting.tag, posting.heard),
            swiped = swiped(posting),
            buttons = AlertButtons.of(posting, facts).map { AlertButton(label(it), it) },
            whenMs = posting.listDateMs.takeIf { it > 0 },
            number = 0,
            isProblem = false,
        )
    }

    private fun label(tap: AlertTap): String =
        when (tap.kind) {
            TapKind.COPY -> tap.code?.let(words::copy) ?: words.word(Word.COPY_CODE)
            TapKind.MARK_READ -> words.word(Word.MARK_READ)
            else -> tap.slot?.let(words::replySim) ?: words.word(Word.REPLY)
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
        val (title, text) =
            when (posting.key.kind) {
                ProblemKind.UNSENT -> {
                    if (facts.isSendSure) {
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

                ProblemKind.REPLY_LOST -> {
                    Word.REPLY_LOST to null
                }
            }
        val kind = if (posting.chatKey == null) TapKind.APP else TapKind.CHAT
        return plain(
            posting,
            title = words.word(title),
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
