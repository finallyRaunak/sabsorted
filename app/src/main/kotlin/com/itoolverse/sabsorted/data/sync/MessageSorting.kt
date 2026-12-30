// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.warningsText
import com.itoolverse.sabsorted.data.decisions.wordsOf
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.Prints
import com.itoolverse.sabsorted.data.identity.contentPrintsOf
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.search.searchExtra
import com.itoolverse.sabsorted.data.search.searchText
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.WordSpamRule
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

/** The parser's full sort, without any decision of the person. */
fun interface FullSort {
    fun sort(
        message: IncomingMessage,
        facts: SenderFacts,
    ): SortResult
}

/** The parser's trial of one of the person's word rules on a message. */
fun interface RuleTry {
    fun tried(
        rule: WordSpamRule,
        sender: String?,
        text: String,
    ): RuleTrial
}

/** How one page is sorted. */
class SortRun(
    /** How often rows had been marked stale when the page was taken up. */
    val staleMarks: Long = 0,
    val isImport: Boolean = false,
    val countries: CountryOfSim? = null,
    /** Whether kept written-to numbers may still be read again, which is done at most once for one write. */
    val readAgain: AtomicBoolean = AtomicBoolean(true),
)

/**
 * Sorts messages by the rules alone. The person's word rules are tried, and nothing else of their decisions:
 * that is applied when the row is written. Holds no lock and writes nothing.
 */
class MessageSorting(
    private val senders: SenderFactsReader,
    private val countries: Countries,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
    private val full: FullSort = FullSort { message, facts -> MessageSorter().sort(message, facts) },
    private val trial: RuleTry = RuleTry { rule, sender, text -> MessageSorter().tryRule(rule, sender, text) },
) {
    /** In the order of [messages]. [earlier] holds the rows these messages have now. */
    suspend fun sort(
        messages: List<StoredMessage>,
        decisions: DecisionSnapshot,
        earlier: Map<MessageRef, MessageRow>,
        run: SortRun = SortRun(),
    ): List<SortedMessage> {
        if (messages.isEmpty()) return emptyList()
        val own = ownNumbers()
        noteWritten(messages)
        val countryOf = run.countries ?: countries.remembering()
        // Read only for a page that has something to sort.
        var lookup: SenderLookup? = null
        return messages.map { message ->
            val prints = keptPrints(message, earlier[message.ref], own)
            val before =
                earlier[message.ref]?.takeIf { it.exactPrint == prints.exact && it.ruleCategory != null }
            if (before != null && before.ruleVersion == RULE_VERSION) {
                kept(message, before, decisions)
            } else {
                val known = lookup ?: senders.read(run.staleMarks, run.isImport).also { lookup = it }
                val country = countryOf.ofSim(message.subId)
                val first = anew(message, prints, known, country, own, decisions)
                if (!isDoubtfulMark(first, known, run)) {
                    first
                } else {
                    // The person may have written to this number from another app a moment ago.
                    senders.forget()
                    val fresh = senders.read(run.staleMarks, run.isImport).also { lookup = it }
                    val wrote = fresh.hasWrittenTo(message.sender)
                    if (wrote) anew(message, prints, fresh, country, own, decisions) else first
                }
            }
        }
    }

    // A new message marked because kept numbers do not hold its sender. Says yes once for a write.
    private fun isDoubtfulMark(
        sorted: SortedMessage,
        lookup: SenderLookup,
        run: SortRun,
    ) = !run.isImport &&
        lookup.writtenKept &&
        sorted.facts.scamFinding != null &&
        run.readAgain.compareAndSet(true, false)

    /** The next page reads contacts and written-to numbers anew. */
    suspend fun forgetSenders() = senders.forget()

    private suspend fun noteWritten(messages: List<StoredMessage>) {
        val to =
            messages
                .filter { !it.box.isIncoming && it.box != MessageBox.DRAFT }
                .flatMap { message -> message.parties.filter { it.role != PartyRole.FROM }.map { it.address } }
        if (to.isNotEmpty()) senders.wrote(to)
    }

    // Not sorted again; only word rules made since are tried.
    private fun kept(
        message: StoredMessage,
        before: MessageRow,
        decisions: DecisionSnapshot,
    ): SortedMessage {
        val facts =
            if (before.rulesSeq < decisions.wordRulesSeq) {
                // A rule that cannot be tried leaves the row as it is.
                guarded({ asBefore(before) }) {
                    SortedFacts.of(before, caughtBy(message, decisions), decisions.wordRulesSeq)
                }
            } else {
                asBefore(before)
            }
        return SortedMessage(facts, null, null)
    }

    private fun asBefore(row: MessageRow) = SortedFacts.of(row, row.wordRuleIds, row.rulesSeq)

    @Suppress("LongParameterList") // All that one message is sorted with.
    private suspend fun anew(
        message: StoredMessage,
        prints: Prints,
        lookup: SenderLookup,
        country: String?,
        own: OwnNumbers,
        decisions: DecisionSnapshot,
    ): SortedMessage =
        guarded({ failed(message, prints, own, decisions) }) {
            val result =
                if (message.box.isIncoming) {
                    val incoming =
                        IncomingMessage(
                            message.sender,
                            textOf(message),
                            Instant.ofEpochMilli(message.dateMs),
                            clock.zone(),
                        )
                    full.sort(incoming, lookup.factsOf(message.sender, country))
                } else {
                    null
                }
            val shown =
                message.parties
                    .filter { if (message.box.isIncoming) it.role == PartyRole.FROM else !own.isOwn(it.address) }
                    .map { it.address }
            val names = shown.mapNotNull { lookup.nameOf(it, country) }
            val values = result?.let(::valuesOf).orEmpty()
            val brand = result?.sender?.brandName
            val search =
                SearchRow(
                    0,
                    searchText(textOf(message)),
                    searchText((shown + listOfNotNull(brand.takeIf { names.isEmpty() })).joinToString(" ")),
                    searchExtra(values, brand),
                    searchText(names.joinToString(" ")),
                )
            val namesMissed = !lookup.hasContacts && shown.isNotEmpty()
            SortedMessage(factsOf(message, prints, own, result, decisions), values, search, namesMissed)
        }

    private fun factsOf(
        message: StoredMessage,
        prints: Prints,
        own: OwnNumbers,
        result: SortResult?,
        decisions: DecisionSnapshot,
    ) = SortedFacts(
        fingerprint = prints.fingerprint,
        exactPrint = prints.exact,
        senderKind = result?.sender?.kind,
        messageType = result?.sender?.type,
        senderCheck = result?.sender?.check,
        brandId = result?.sender?.brandId,
        // Without a result: the person sent it, and no rules are asked.
        ruleCategory = result?.byRules?.category ?: Category.PEOPLE,
        ruleReason = result?.byRules?.reason,
        ruleWarnings = warningsText(result?.warnings.orEmpty()),
        scamFinding = result?.possibleScam,
        codeProtected = result?.codes?.isProtected == true,
        wordRuleIds = caughtBy(message, decisions),
        rulesSeq = decisions.wordRulesSeq,
        ruleVersion = RULE_VERSION,
        sortedAt = clock.nowMs(),
        tags = result?.tags.orEmpty().joinToString("") { "${it.name}," },
        contentPrints = contentPrintsOf(message, own),
    )

    // Shown in General (RULE-54). Whether money moved is not known, so no word rule acts on it, and whether it
    // holds a code is asked of the quick check: when that fails too, it does.
    private fun failed(
        message: StoredMessage,
        prints: Prints,
        own: OwnNumbers,
        decisions: DecisionSnapshot,
    ): SortedMessage {
        val protected =
            message.box.isIncoming && quickCheckFindsCode(message, clock.zone())
        val facts =
            SortedFacts(
                prints.fingerprint,
                prints.exact,
                null,
                null,
                null,
                null,
                Category.GENERAL,
                Reason.SORTING_FAILED,
                "",
                null,
                protected,
                "",
                decisions.wordRulesSeq,
                RULE_VERSION,
                clock.nowMs(),
                "",
                contentPrintsOf(message, own),
            )
        val body = guarded({ "" }) { searchText(textOf(message)) }
        val sender = guarded({ "" }) { searchText(message.sender.orEmpty()) }
        return SortedMessage(facts, emptyList(), SearchRow(0, body, sender, ""))
    }

    private fun caughtBy(
        message: StoredMessage,
        decisions: DecisionSnapshot,
    ): String {
        if (!message.box.isIncoming) return ""
        return decisions.wordRules
            .filter { rule ->
                val words = WordSpamRule(wordsOf(rule.value), Instant.ofEpochMilli(rule.createdAt))
                trial.tried(words, message.sender, textOf(message)) == RuleTrial.CAUGHT
            }.joinToString("") { "${it.id}," }
    }
}

/** An SMS's text; of a picture message, its subject and its text parts. */
internal fun textOf(message: StoredMessage): String =
    if (message.ref.kind == MessageKind.SMS) {
        message.body
    } else {
        (listOfNotNull(message.subject) + message.parts.mapNotNull { it.text }).joinToString("\n")
    }

/** What the parser's quick check says of a message that full sorting has not read. When it fails, true. */
internal fun quickCheckFindsCode(
    message: StoredMessage,
    zone: ZoneId,
): Boolean =
    guarded({ true }) {
        val arrived = Instant.ofEpochMilli(message.dateMs)
        val check = MessageSorter().quickCheck(message.sender, textOf(message), arrived, zone)
        check.failed || check.codes.isProtected
    }

// A message that breaks a reader is shown unsorted and the others go on. What was thrown may quote it.
@Suppress("TooGenericExceptionCaught", "SwallowedException")
private inline fun <T> guarded(
    otherwise: () -> T,
    work: () -> T,
): T =
    try {
        work()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (ignored: Exception) {
        otherwise()
    } catch (ignored: StackOverflowError) {
        otherwise()
    }

// A row keeps the print it has where that is of the message as it is read now, also one made while other
// numbers were this phone's: a note beside it holds the same one.
private fun keptPrints(
    message: StoredMessage,
    row: MessageRow?,
    own: OwnNumbers,
): Prints {
    val now = printsOf(message, own)
    val had = row?.exactPrint?.takeIf { it != now.exact && isExactPrintOf(it, message, own) }
    return had?.let { Prints(now.fingerprint, it) } ?: now
}
