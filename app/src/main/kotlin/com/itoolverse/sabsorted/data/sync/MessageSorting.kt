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
import com.itoolverse.sabsorted.data.identity.printsOf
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
import kotlin.coroutines.cancellation.CancellationException

/** The parser's full sort, without any decision of the person. */
fun interface FullSort {
    fun sort(
        message: IncomingMessage,
        facts: SenderFacts,
    ): SortResult
}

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
) {
    /** In the order of [messages]. [earlier] holds the rows these messages have now. */
    suspend fun sort(
        messages: List<StoredMessage>,
        decisions: DecisionSnapshot,
        earlier: Map<MessageRef, MessageRow>,
    ): List<SortedMessage> {
        if (messages.isEmpty()) return emptyList()
        val own = ownNumbers()
        val lookup = senders.read()
        return messages.map { message ->
            val prints = printsOf(message, own)
            val before =
                earlier[message.ref]?.takeIf { it.exactPrint == prints.exact && it.ruleCategory != null }
            if (before != null && before.ruleVersion == RULE_VERSION) {
                kept(message, before, decisions)
            } else {
                anew(message, prints, lookup, own, decisions)
            }
        }
    }

    // Not sorted again; only word rules made since are tried.
    private fun kept(
        message: StoredMessage,
        before: MessageRow,
        decisions: DecisionSnapshot,
    ): SortedMessage {
        val facts =
            if (before.rulesSeq < decisions.wordRulesSeq) {
                SortedFacts.of(before, caughtBy(message, decisions), decisions.wordRulesSeq)
            } else {
                SortedFacts.of(before, before.wordRuleIds, before.rulesSeq)
            }
        return SortedMessage(facts, null, null)
    }

    @Suppress("LongParameterList") // All that one message is sorted with.
    private suspend fun anew(
        message: StoredMessage,
        prints: Prints,
        lookup: SenderLookup,
        own: OwnNumbers,
        decisions: DecisionSnapshot,
    ): SortedMessage {
        val country = countries.ofSim(message.subId)
        return guarded({ failed(message, prints, decisions) }) {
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
                    searchText((shown + names.ifEmpty { listOfNotNull(brand) }).joinToString(" ")),
                    searchExtra(values, brand),
                )
            SortedMessage(factsOf(message, prints, result, decisions), values, search)
        }
    }

    private fun factsOf(
        message: StoredMessage,
        prints: Prints,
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
    )

    // Shown in General (RULE-54). Whether money moved is not known, so no word rule acts on it, and whether it
    // holds a code is asked of the quick check: when that fails too, it does.
    private fun failed(
        message: StoredMessage,
        prints: Prints,
        decisions: DecisionSnapshot,
    ): SortedMessage {
        val protected =
            message.box.isIncoming &&
                guarded({ true }) {
                    val at = Instant.ofEpochMilli(message.dateMs)
                    val check = MessageSorter().quickCheck(message.sender, textOf(message), at, clock.zone())
                    check.failed || check.codes.isProtected
                }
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
        val sorter = MessageSorter()
        return decisions.wordRules
            .filter { rule ->
                val words = WordSpamRule(wordsOf(rule.value), Instant.ofEpochMilli(rule.createdAt))
                sorter.tryRule(words, message.sender, textOf(message)) == RuleTrial.CAUGHT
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
