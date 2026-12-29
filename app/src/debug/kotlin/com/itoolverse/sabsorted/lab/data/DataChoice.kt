// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Which messages get which decision, chosen by a seed.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.isIncoming
import kotlin.random.Random

/** The word that filled messages carry now and then, for the word rule. */
internal const val RULE_WORD = "zqwordrule"

/** One act on one message and its sender or chat. */
internal enum class Choice {
    STAR,
    CORRECT_ONE,
    CORRECT_SENDER,
    BLOCK,
    TRUST,
    MUTE_SENDER,
    ARCHIVE,
    BIN,
    SPAM_CHAT,
    NOT_SPAM,
    PIN,
}

internal class Chosen(
    val picks: Map<Choice, MessageRow>,
    /** A group chat to mute, or a chat of its own when there is no group. */
    val muted: MessageRow?,
    val isGroup: Boolean,
) {
    val refs: Map<Choice, MessageRef> get() = picks.mapValues { MessageRef(it.value.kind, it.value.providerId) }
}

/** Each act gets a sender and a chat of its own, so that none undoes or covers another. */
internal fun choose(
    rows: List<MessageRow>,
    seed: Long,
): Chosen {
    val random = Random(seed)
    val eligible =
        rows
            .filter {
                it.box.isIncoming && it.senderKey != null && it.ruleCategory != null && !it.codeProtected &&
                    !isGroupChat(it.chatKey)
            }.sortedWith(compareBy({ it.kind }, { it.providerId }))
            .shuffled(random)
    val senders = HashSet<String>()
    val chats = HashSet<String>()
    val distinct = eligible.filter { senders.add(checkNotNull(it.senderKey)) && chats.add(it.chatKey) }
    val picks = Choice.entries.zip(distinct).toMap()
    val group = rows.filter { isGroupChat(it.chatKey) }.sortedBy { it.providerId }.randomOrNull(random)
    return Chosen(picks, group ?: distinct.getOrNull(Choice.entries.size), group != null)
}
