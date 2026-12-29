// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The person's own spam rules (RULE-44).
@file:Suppress("MatchingDeclarationName") // Named for the matching; the class is only what it asks for.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SenderSpamRule
import com.itoolverse.sabsorted.parser.SpamRule
import com.itoolverse.sabsorted.parser.WordSpamRule
import com.itoolverse.sabsorted.parser.sender.senderIdentity
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Word

/** What keeps a message out of reach of a rule. Trusted senders are the caller's to skip. */
internal class RuleGuards(
    val codeProtected: Boolean,
    val moneyMoved: Boolean,
    val government: Boolean,
)

internal fun matchesRule(
    rule: SpamRule,
    sender: String?,
    text: MessageText,
    guards: RuleGuards,
    // Given by a caller with many rules, so that the sender is read once for all of them.
    from: Lazy<String?> = lazy { senderIdentity(sender) },
): Boolean =
    !guards.codeProtected &&
        when (rule) {
            is SenderSpamRule -> senderIdentity(rule.sender)?.let { it == from.value } == true
            is WordSpamRule -> !guards.moneyMoved && !guards.government && rule.words.any { holds(text, it) }
        }

// Not Phrases: that reads the forms of our own word lists, and a person may type anything.
private fun holds(
    text: MessageText,
    entry: String,
): Boolean {
    val read = MessageText.of(entry)
    val wanted = read.words
    // An entry of marks alone has no words and must not match every message. Neither must the start
    // of an entry too long to be read whole.
    if (wanted.isEmpty() || read.cut) return false
    return (0..text.words.size - wanted.size).any { at ->
        wanted.indices.all {
            val word = text.words[at + it]
            isSame(word, wanted[it]) &&
                word.sentence - text.words[at].sentence == wanted[it].sentence - wanted[0].sentence
        }
    }
}

// `Rs 500` and `rs.500` are one amount.
private fun isSame(
    word: Word,
    wanted: Word,
): Boolean {
    val amount = wanted.amount
    return if (amount == null) word.text == wanted.text else word.amount?.paise == amount.paise
}
