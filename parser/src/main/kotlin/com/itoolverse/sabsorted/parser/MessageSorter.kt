// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Joins the finders into one result, in the order of RULE-15.

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.money.findMovement
import com.itoolverse.sabsorted.parser.otp.findCodes
import com.itoolverse.sabsorted.parser.sender.SenderName
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.sorting.Decided
import com.itoolverse.sabsorted.parser.sorting.Once
import com.itoolverse.sabsorted.parser.sorting.SORTING_FAILED
import com.itoolverse.sabsorted.parser.sorting.TimeLimit
import com.itoolverse.sabsorted.parser.sorting.categoryByRules
import com.itoolverse.sabsorted.parser.sorting.failedResult
import com.itoolverse.sabsorted.parser.sorting.fullResult
import com.itoolverse.sabsorted.parser.sorting.movedCategory
import com.itoolverse.sabsorted.parser.sorting.placementFor
import com.itoolverse.sabsorted.parser.sorting.readFindings
import com.itoolverse.sabsorted.parser.sorting.ruleHits
import com.itoolverse.sabsorted.parser.spam.RuleGuards
import com.itoolverse.sabsorted.parser.spam.WarningInput
import com.itoolverse.sabsorted.parser.spam.findWarnings
import com.itoolverse.sabsorted.parser.spam.matchesRule
import com.itoolverse.sabsorted.parser.spam.mayBeAutomaticSpam
import com.itoolverse.sabsorted.parser.text.MessageText
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** What trying a rule on a sample message shows (RULE-45). */
enum class RuleTrial { CAUGHT, NOT_MATCHED, STOPPED_BY_CODE, STOPPED_BY_MONEY, STOPPED_BY_GOVERNMENT }

// One for all sorters, so that any full sort makes the list ready for later quick checks.
private val bundledList = lazy { BrandDirectory.bundled }

private val INDIA by lazy { ZoneId.of("Asia/Kolkata") }

// Loading classes, word lists and patterns takes far longer than sorting a message, and happens once.
private val processWarmUp = Once(::sortMadeUpMessage)

private const val MADE_UP =
    "482915 is your OTP to pay Rs 500.00. Rs 500.00 debited from a/c XX0000. Power bill due on 5 Jan. " +
        "Order 00000 is out for delivery: https://warm.example or call 1800 000 0000."

private fun sortMadeUpMessage() {
    val sorter = MessageSorter(bundledList, { 0L }, Once {})
    val message = IncomingMessage("+915550000000", MADE_UP, Instant.EPOCH, ZoneOffset.UTC)
    val quick = sorter.quickCheck(message.sender, message.body, message.receivedAt, message.zone)
    sorter.sort(message, quick = quick)
}

class MessageSorter internal constructor(
    private val brands: Lazy<BrandDirectory>,
    private val nanoTime: () -> Long,
    private val warming: Once,
) {
    /** Uses the bundled list, which is loaded by the first [sort]. */
    constructor(nanoTime: () -> Long = System::nanoTime) : this(bundledList, nanoTime, processWarmUp)

    constructor(brands: BrandDirectory, nanoTime: () -> Long = System::nanoTime) :
        this(lazyOf(brands), nanoTime, processWarmUp)

    /**
     * Loads the brand list and sorts a made-up message once in the process, so that the first real
     * message is not slowed by it. Call it off the receive path. [sort] calls it if nobody has;
     * [quickCheck] neither calls it nor waits for it. It may be called from any thread. An exception or a
     * stack that runs out is not passed on; other errors, such as a class that fails to load, are.
     */
    fun warmUp() {
        neverThrowing({}) {
            brands.value
            warming.run()
        }
    }

    fun quickCheck(
        sender: String?,
        body: String,
        receivedAt: Instant,
        zone: ZoneId,
        coveredBySenderRule: Boolean = false,
    ): QuickCheck {
        val loaded = if (brands.isInitialized()) brands.value else null
        return checkQuickly(sender, body, receivedAt, zone, coveredBySenderRule, loaded)
    }

    /**
     * A message that cannot be sorted, by an exception or a stack that runs out, is shown in the inbox
     * (RULE-54). Other errors are passed on.
     *
     * [earlier] is what a run before said (RULE-51). [quick] is used only when it was made from this
     * message.
     */
    fun sort(
        message: IncomingMessage,
        facts: SenderFacts = SenderFacts(),
        decisions: PersonDecisions = PersonDecisions(),
        quick: QuickCheck? = null,
        earlier: EarlierResult? = null,
    ): SortResult {
        warmUp()
        val own = quick?.takeUnless { it.failed || !it.isOf(message) }
        var codes = own?.codes?.let { keptProtected(it, earlier) }
        return neverThrowing({ failed(message, decisions, codes, earlier) }) {
            val list = brands.value
            val limit = TimeLimit(nanoTime)
            val arrival = message.receivedAt.atZone(message.zone).toLocalDate()
            val text = limit.step { MessageText.of(message.body) }
            val known =
                codes ?: keptProtected(findCodes(text, message.receivedAt, message.zone), earlier).also { codes = it }
            val sender = limit.step { readSender(message.sender) }
            val found = readFindings(text, sender, known, list, arrival, limit)

            // Steps 1 to 7.
            // No pattern runs when sorting again for something the person did.
            val acted = earlier?.place == EarlierPlace.JUST_ACTED
            val automatic =
                found.pattern?.takeIf {
                    !acted && mayBeAutomaticSpam(sender.kind, facts, false, false, known.isProtected)
                }
            val guards =
                RuleGuards(known.isProtected, found.movement != null, sender.type == MessageType.GOVERNMENT)
            val rules = limit.step { ruleHits(decisions.spamRules, message.sender, text, guards) }
            val placement = placementFor(decisions, known.isProtected, rules, automatic, earlier)

            // Steps 8 to 24.
            val byRules = categoryByRules(found, facts)
            val shown = movedCategory(decisions.moves) ?: byRules

            val warningInput = WarningInput(sender.kind, facts, found.movement, found.pattern, found.namesBrand)
            val warnings = limit.step { findWarnings(text, found.links, warningInput) }
            // RULE-51: a message that was showing never gets an automatic spam result.
            val spam = automatic?.reason.takeIf { earlier?.place != EarlierPlace.SHOWN }
            val decided = Decided(byRules, shown, placement, spam)
            // The phone may be in a zone where the day is not yet the one the sender in India writes.
            val today = maxOf(arrival, message.receivedAt.atZone(INDIA).toLocalDate())
            fullResult(found, decided, warnings, arrival..today, limit)
        }
    }

    fun tryRule(
        rule: SpamRule,
        sender: String?,
        body: String,
    ): RuleTrial = neverThrowing({ RuleTrial.NOT_MATCHED }) { tried(rule, sender, body) }

    private fun tried(
        rule: SpamRule,
        sender: String?,
        body: String,
    ): RuleTrial {
        val text = MessageText.of(body)
        val open = RuleGuards(codeProtected = false, moneyMoved = false, government = false)
        if (!matchesRule(rule, sender, text, open)) return RuleTrial.NOT_MATCHED
        val name = readSender(sender)
        val words = rule is WordSpamRule
        return when {
            findCodes(text, Instant.now(), ZoneOffset.UTC).isProtected -> RuleTrial.STOPPED_BY_CODE
            words && findMovement(text, name.kind) != null -> RuleTrial.STOPPED_BY_MONEY
            words && name.type == MessageType.GOVERNMENT -> RuleTrial.STOPPED_BY_GOVERNMENT
            else -> RuleTrial.CAUGHT
        }
    }

    /**
     * Only the person's own decisions place a failed message. Word rules are left out, because
     * whether money moved is not known, and nothing moves when no code could be looked for.
     */
    private fun failed(
        message: IncomingMessage,
        decisions: PersonDecisions,
        found: CodeResult?,
        earlier: EarlierResult?,
    ): SortResult {
        val codes =
            found
                ?: neverThrowing({ null }) {
                    findCodes(MessageText.of(message.body), message.receivedAt, message.zone)
                }?.let { keptProtected(it, earlier) }
        val protected = codes?.isProtected ?: true
        val sender: SenderName = readSender(message.sender)
        val senderRules = decisions.spamRules.filterIsInstance<SenderSpamRule>()
        val guards = RuleGuards(protected, moneyMoved = false, government = false)
        val rules = ruleHits(senderRules, message.sender, MessageText.of(""), guards)
        return failedResult(
            sender,
            codes ?: CodeResult(emptyList(), earlier?.codeProtected == true, null),
            movedCategory(decisions.moves) ?: SORTING_FAILED,
            placementFor(decisions, protected, rules, pattern = null, earlier),
        )
    }

    // RULE-51: once protected as a code, always protected.
    private fun keptProtected(
        codes: CodeResult,
        earlier: EarlierResult?,
    ): CodeResult =
        if (earlier?.codeProtected == true && !codes.isProtected) {
            CodeResult(codes.codes, true, codes.purpose)
        } else {
            codes
        }
}
