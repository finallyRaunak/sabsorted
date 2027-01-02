package com.itoolverse.sabsorted.data.decisions

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.SpamRule
import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.WordSpamRule
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

private const val WORD_SEPARATOR = "\n"
private val LINE_BREAKS = Regex("\\R")

/** A word rule's value as its words. */
internal fun wordsOf(value: String): List<String> = value.split(WORD_SEPARATOR)

/**
 * The only writer of the person's decisions. Each act is one transaction on user.db, under one change number.
 * derived.db is only read, for what it knows of messages, and an act goes on without it. When user.db is not to
 * be had, or cannot be written, this is thrown, and nothing was changed.
 */
@Suppress("LongParameterList", "TooManyFunctions") // One function for each decision a person can make.
class DecisionWriter(
    private val databases: DatabaseAccess,
    store: MessageStore,
    countries: Countries,
    formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
    private val lock: DecisionLock,
) {
    private val messages = SeenMessages(databases, store, countries, formatter, ownNumbers, clock)

    // The change that last set each thing, so that Undo leaves a later act alone even where it wrote the same.
    private val lastSet = ConcurrentHashMap<String, Long>()

    suspend fun setStarred(
        message: MessageHandle,
        starred: Boolean,
    ): Decided =
        onMessages(messages.shown(listOf(message))) { seen ->
            val now = clock.nowMs()
            seen.forEach { one -> onNote(one, now, STAR) { if (starred) it ?: now else null } }
        }

    suspend fun moveTo(
        message: MessageHandle,
        category: Category,
        alsoFuture: Boolean,
    ): Decided {
        val seen = messages.shown(listOf(message))
        if (alsoFuture && seen?.any { it.senderKey == null } == true) return Decided(DecisionOutcome.NO_SENDER)
        return onMessages(seen) { found ->
            val now = clock.nowMs()
            found.forEach { one -> onNote(one, now, CATEGORY) { category } }
            if (alsoFuture) found.forEach { correct(checkNotNull(it.senderKey), category, now) }
        }
    }

    suspend fun setArchived(
        chatKey: String,
        archived: Boolean,
    ): Decided =
        onMessages(messages.chat(chatKey)) { seen ->
            val now = clock.nowMs()
            seen.forEach { one -> onNote(one, now, ARCHIVED) { if (archived) it ?: now else null } }
        }

    suspend fun moveToBin(handles: List<MessageHandle>): Decided = bin(handles) { it }

    /**
     * For "Delete old codes", which the person did not ask for now: one they starred, kept, binned or moved is
     * left, as its note says in the same transaction.
     */
    suspend fun moveOldCodesToBin(handles: List<MessageHandle>): Decided =
        bin(handles) { seen ->
            val movedSenders =
                dao
                    .corrections()
                    .filter { it.removedAt == null && it.category != Category.OTP }
                    .mapTo(mutableSetOf()) { it.senderKey }
            seen.filter { one ->
                one.senderKey !in movedSenders &&
                    dao.notesAt(one.ref.kind, listOf(one.ref.id)).none {
                        it.starredAt != null || it.keptAt != null || it.binAt != null ||
                            (it.correctedCategory != null && it.correctedCategory != Category.OTP)
                    }
            }
        }

    private suspend fun bin(
        handles: List<MessageHandle>,
        mayBin: suspend Change.(List<Seen>) -> List<Seen>,
    ): Decided {
        val seen = messages.shown(handles)
        val equal = seen?.let { messages.countEqual(it) }.orEmpty()
        return onMessages(seen) { found ->
            val now = clock.nowMs()
            mayBin(found).forEach { one ->
                onNote(one, now, BIN) { if (it.binAt != null) it else Bin(now, equal[one.ref], it.keptAt) }
            }
        }
    }

    /**
     * The store is asked under the lock, so that a message removed for good is never said to be back:
     * [DecisionOutcome.MESSAGE_CHANGED] then, also where the others of [handles] were taken out.
     */
    suspend fun takeOutOfBin(handles: List<MessageHandle>): Decided =
        lock.withLock {
            val seen = messages.shown(handles)
            val decided =
                onMessages(seen, ::write) { found ->
                    val now = clock.nowMs()
                    found.forEach { one ->
                        onNote(one, now, BIN) { if (it.binAt == null) it else Bin(null, null, now) }
                    }
                }
            val isAllThere = seen == null || seen.size == handles.distinctBy { it.ref }.size
            if (isAllThere) decided else Decided(DecisionOutcome.MESSAGE_CHANGED, decided.undo)
        }

    suspend fun markSpam(chatKey: String): Decided =
        onMessages(messages.chat(chatKey)) { seen ->
            val now = clock.nowMs()
            seen.filter { it.incoming && !it.codeProtected }.forEach { one ->
                onNote(one, now, SPAM) {
                    val notSpamAt = it.notSpamAt
                    val stands = it.markedAt != null && (notSpamAt == null || it.markedAt > notSpamAt)
                    // The later choice wins, also when the clock stands or has gone back.
                    if (stands) it else it.copy(markedAt = maxOf(now, (notSpamAt ?: 0) + 1))
                }
            }
            if (!isGroupChat(chatKey)) {
                seen.mapNotNull { it.peerKey }.distinct().forEach {
                    enliven(
                        SpamSlot(SpamRuleType.SENDER, it, now),
                        now,
                    )
                }
            }
        }

    suspend fun notSpam(handles: List<MessageHandle>): Decided =
        onMessages(messages.shown(handles)) { seen ->
            val now = clock.nowMs()
            seen.forEach { notSpam(it, now) }
        }

    suspend fun setOnList(
        senderKey: String,
        list: SenderList,
        listed: Boolean,
    ): Decided {
        if (senderKey.isBlank()) return Decided(DecisionOutcome.NO_SENDER)
        return commit {
            val now = clock.nowMs()
            val slot = ListSlot(senderKey, list, now)
            val opposite =
                when (list) {
                    SenderList.BLOCKED -> SenderList.TRUSTED
                    SenderList.TRUSTED -> SenderList.BLOCKED
                    SenderList.MUTED, SenderList.NOT_SPAM -> null
                }
            val trust = ListSlot(senderKey, SenderList.TRUSTED, now)
            val wasTrusted = trust.read(dao).isLive
            together {
                if (!listed) {
                    remove(slot, now)
                } else {
                    enliven(slot, now)
                    opposite?.let { remove(ListSlot(senderKey, it, now), now) }
                }
            }
            if (wasTrusted && !trust.read(dao).isLive) countAgain(senderKey)
        }
    }

    suspend fun setGroupMuted(
        chatKey: String,
        muted: Boolean,
    ): Decided = setChat(ChatSlot(chatKey, ChatMark.MUTED), muted)

    suspend fun setPinned(
        chatKey: String,
        pinned: Boolean,
    ): Decided = setChat(ChatSlot(chatKey, ChatMark.PINNED), pinned)

    /** Words the parser cannot read are left out; with none left, nothing is changed. */
    suspend fun addWordRule(words: List<String>): Decided {
        val readable = words.map { it.replace(LINE_BREAKS, " ").trim() }.filter(::isReadable).distinct()
        if (readable.isEmpty()) return Decided(DecisionOutcome.DONE)
        val value = readable.joinToString(WORD_SEPARATOR)
        return commit {
            val now = clock.nowMs()
            enliven(SpamSlot(SpamRuleType.WORDS, value, now), now)
        }
    }

    suspend fun removeSpamRule(shown: SpamRule): Decided {
        var isThere = false
        val decided = commit { isThere = removeRule(shown, clock.nowMs()) }
        return if (isThere) decided else Decided(DecisionOutcome.MESSAGE_CHANGED)
    }

    /**
     * Returns true when a word rule came into force, which sorting has to hear of; asked again for the same act,
     * the same.
     *
     * @throws DatabaseUnavailable for an act on a user.db that has been replaced since: nothing is changed.
     */
    suspend fun undo(undo: Undo): Boolean = lock.withLock { takeBack(undo as ActUndo) }

    private suspend fun takeBack(act: ActUndo): Boolean {
        val gone =
            gone(
                act.steps
                    .flatten()
                    .mapNotNull { it.noteId }
                    .distinct(),
            )
        // The store is asked before the transaction, not inside it.
        val equalNow = equalNow(act.steps.flatten().mapNotNull { it.binnedAgain })
        var wordRuleLive = false
        var isOfThisFile = false
        write {
            isOfThisFile = generationId == act.generationId
            if (!isOfThisFile) return@write
            act.steps.asReversed().forEach { group ->
                val untouched =
                    group.none { it.noteId in gone } &&
                        group.all { step ->
                            step.slot.keys.all { lastSet[keyOf(generationId, it)] == act.seq } && step.holds(dao)
                        }
                if (untouched) {
                    group.forEach { step ->
                        step.revert(this, step.binnedAgain?.let(equalNow::get))
                        if (afterRevert(step.slot)) wordRuleLive = true
                    }
                }
            }
            // An Undo writes back bin times as they were, which a correction since may have made later.
            lock.correction?.takeIf { it.change >= act.seq }?.let {
                if (removals.correctBinTimes(it.steppedToMs, it.atMs, seq) > 0) wrote("bin-times")
            }
        }
        if (!isOfThisFile) throw DatabaseUnavailable()
        act.metGone = gone.isNotEmpty()
        if (wordRuleLive) act.broughtWordRuleBack = true
        return act.broughtWordRuleBack
    }

    // By note, how many messages equal its own are in the store. None for a note at no message, or where the
    // store does not say.
    private suspend fun equalNow(noteIds: List<Long>): Map<Long, Int?> =
        noteIds
            .chunked(PAGE)
            .flatMap { ids ->
                val notes = databases.requireUser { it.dao().notesById(ids) }
                val linked =
                    notes.mapNotNull { note ->
                        note.providerId?.let { MessageRef(note.kind, it) to note }
                    }
                val seen = messages.shown(linked.map { (ref, note) -> MessageHandle(ref, note.exactPrint) })
                val counts = seen?.let { messages.countEqual(it) }.orEmpty()
                linked.map { (ref, note) -> note.id to counts[ref] }
            }.toMap()

    // The notes that went with their message, and those in the bin whose message the store no longer holds. Where
    // the store does not answer, none is known to be gone: an Undo in the moment between a delete and its note's
    // removal then says done.
    private suspend fun gone(noteIds: List<Long>): Set<Long> =
        noteIds
            .chunked(PAGE)
            .flatMap { ids ->
                val notes = databases.requireUser { it.dao().notesById(ids) }
                val binned =
                    notes.mapNotNull { note ->
                        note.providerId
                            ?.takeIf { note.binAt != null }
                            ?.let { MessageHandle(MessageRef(note.kind, it), note.exactPrint) to note.id }
                    }
                val there = messages.shown(binned.map { it.first })?.mapTo(mutableSetOf()) { it.ref }
                val deleted = if (there == null) emptyList() else binned.filter { it.first.ref !in there }
                ids - notes.map { it.id }.toSet() + deleted.map { it.second }
            }.toSet()

    // Undo of a trust ends it, as removing it does. Returns true for a word rule that is in force again.
    private suspend fun Change.afterRevert(slot: Slot<*>): Boolean {
        if (slot is ListSlot && slot.list == SenderList.TRUSTED && !slot.read(dao).isLive) countAgain(slot.senderKey)
        return slot is SpamSlot && slot.type == SpamRuleType.WORDS && slot.read(dao).isLive
    }

    /**
     * For a message that has just arrived in the chat: no message of it stays archived (BIN-1). One that is
     * not newer than the chat's archive mark, as [arrivedMs] tells, was only found late and changes nothing.
     * Returns false when the store did not answer, and then the caller tries again.
     */
    suspend fun unarchive(
        chatKey: String,
        arrivedMs: Long = Long.MAX_VALUE,
    ): Boolean {
        var marks: ArchiveMarks
        var overtaken: Boolean
        do {
            overtaken = false
            val (generation, madeBefore) =
                databases.requireUser { checkNotNull(it.dao().info()).generationId to it.dao().latestArchiveChange() }
            marks = archiveMarks(databases, messages, chatKey, clock.nowMs())
            if (marks.ids.isNotEmpty() && arrivedMs > marks.latestMs) {
                // Without the decision lock: see DecisionLock.
                write {
                    // The person archived meanwhile, or the marks are of a file that was replaced: they are looked
                    // up again, so that no chat is split.
                    overtaken = generationId != generation || dao.latestArchiveChange() != madeBefore
                    val now = clock.nowMs()
                    if (!overtaken) marks.ids.forEach { set(NoteSlot(it, ARCHIVED, now, isAct = false), null) }
                }
            }
        } while (overtaken)
        return marks.complete
    }

    private suspend fun setChat(
        slot: ChatSlot,
        on: Boolean,
    ): Decided {
        // A list made while the numbers cannot be read can name a chat by a key that no chat has. This throws then.
        ownNumbers()
        return commit { set(slot, if (on) slot.read(dao) ?: clock.nowMs() else null) }
    }

    private fun isReadable(entry: String): Boolean {
        // The parser's own reading: an entry it finds nothing in does not even match itself.
        val rule = WordSpamRule(listOf(entry), Instant.ofEpochMilli(clock.nowMs()))
        return MessageSorter().tryRule(rule, null, entry) != RuleTrial.NOT_MATCHED
    }

    private suspend fun onMessages(
        seen: List<Seen>?,
        save: suspend (suspend Change.() -> Unit) -> Decided = ::commit,
        work: suspend Change.(List<Seen>) -> Unit,
    ): Decided =
        when {
            seen == null -> Decided(DecisionOutcome.UNAVAILABLE)
            seen.isEmpty() -> Decided(DecisionOutcome.MESSAGE_CHANGED)
            else -> save { work(seen) }
        }

    private suspend fun commit(work: suspend Change.() -> Unit): Decided = lock.withLock { write(work) }

    // One transaction, under the decision lock. The change number is taken only if something was written.
    // Nothing that can fail follows it, so that a saved act is not called unsaved.
    private suspend fun write(work: suspend Change.() -> Unit): Decided {
        val change =
            databases.requireUser { user ->
                user.withWriteTransaction {
                    val info = checkNotNull(user.dao().info()) { "user.db has no information row" }
                    val change = Change(user.dao(), info.lastChange + 1, info.generationId, user.removals())
                    change.work()
                    if (change.written.isNotEmpty()) user.dao().putInfo(info.copy(lastChange = change.seq))
                    change
                }
            }
        // Two acts can get here in either order, and the newer number stays.
        (change.written + change.kept).forEach { key ->
            lastSet.merge(keyOf(change.generationId, key), change.seq) { one, other -> maxOf(one, other) }
        }
        val undo = ActUndo(change.generationId, change.seq, change.steps).takeIf { change.steps.isNotEmpty() }
        return Decided(DecisionOutcome.DONE, undo)
    }

    // What one user.db numbered says nothing of another.
    private fun keyOf(
        generationId: String,
        key: String,
    ) = "$generationId/$key"
}
