// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A table of steps.
@file:Suppress(
    "LongMethod",
    "CyclomaticComplexMethod",
    "ReturnCount",
    "MaxLineLength",
    "NestedBlockDepth",
    "ComplexCondition",
)

// The steps of the person.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first

internal suspend fun SequenceApp.stepOfThePerson(op: Op) {
    when (op.kind) {
        OpKind.STAR -> {
            val (handle, one) = shownNow(op.a) ?: return
            val on = op.b % 3 != 0
            act(listOf(one to listOf("star" to { it.starred = on }))) { repo.setStarred(handle, on) }
        }

        OpKind.CATEGORY -> {
            val (handle, one) = shownNow(op.a) ?: return
            val category = Category.entries.pick(op.b)!!
            act(listOf(one to listOf("category" to { it.category = category }))) {
                repo.moveTo(handle, category, false)
            }
        }

        OpKind.BIN -> {
            val (handle, one) = shownNow(op.a) ?: return
            act(listOf(one to listOf("bin" to { it.binned = true }))) { repo.moveToBin(listOf(handle)) }
        }

        OpKind.OUT_OF_BIN -> {
            val chat = toEnd(lists.chats(MessagePlace.BIN)).pick(op.a) ?: return
            val one = live[chat.newest.handle.ref] ?: return
            act(listOf(one to listOf("bin" to { it.binned = false }))) {
                repo.takeOutOfBin(listOf(chat.newest.handle))
            }
        }

        OpKind.ARCHIVE, OpKind.UNARCHIVE -> {
            val key = someChat(op.a) ?: return
            val now = phone.now
            val on = op.kind == OpKind.ARCHIVE
            val targets =
                ofChat(key).map { one ->
                    one to
                        listOf<Pair<String, (Dec) -> Unit>>(
                            "archive" to {
                                it.archivedAt = if (on) it.archivedAt ?: now else null
                                // One made earlier may be gone already, and is then made now.
                                if (it.archivedAt == null || it.archivedAt == now) it.mayBeUnarchived = false
                                if (on) it.mayBeUnarchived = false
                            },
                        )
                }
            act(targets) { repo.setArchived(key, on) }
        }

        OpKind.MARK_SPAM -> {
            val key = someChat(op.a) ?: return
            val now = phone.now
            val members = ofChat(key)
            val targets =
                members.filter { it.full.box.isIncoming && mayBeMarked(it.stored()) }.map { one ->
                    one to
                        listOf<Pair<String, (Dec) -> Unit>>(
                            "spam" to {
                                val notSpamAt = it.notSpamAt
                                val stands = it.markedAt != null && (notSpamAt == null || it.markedAt!! > notSpamAt)
                                if (!stands) it.markedAt = maxOf(now, (notSpamAt ?: 0) + 1)
                            },
                        )
                }
            val rules =
                if ('\n' in key || key == "UNKNOWN_SENDER") {
                    emptyList()
                } else {
                    val had = spamRules[key]
                    if (isUserThere && had == null) spamRules[key] = now
                    listOf(Back(listOf("rule:$key")) { if (had == null) spamRules.remove(key) })
                }
            act(targets, rules) { repo.markSpam(key) }
        }

        OpKind.NOT_SPAM -> {
            val chats = toEnd(lists.chats(MessagePlace.SPAM))
            val message = chats.pick(op.a)?.newest ?: return
            val one = live[message.handle.ref] ?: return
            val now = phone.now
            val key = senderKeyOf(one)
            val rule = key?.let(spamRules::get)
            val isGroup = '\n' in message.chatKey
            val others = mutableListOf<Back>()
            if (key != null && !isGroup && isUserThere && rule != null) {
                spamRules.remove(key)
                others += Back(listOf("rule:$key")) { spamRules[key] = rule }
            }
            val set: (Dec) -> Unit = {
                it.notSpamAt = maxOf(now, (it.markedAt ?: 0) + 1, (rule ?: 0) + 1, it.notSpamAt ?: 0)
                it.markedAt = null
            }
            act(listOf(one to listOf("spam" to set)), others) { repo.notSpam(listOf(message.handle)) }
        }

        OpKind.BLOCK, OpKind.TRUST -> {
            val key = "PHONE_NUMBER:${phoneSender(1 + op.a % 3)}"
            val on = op.b % 3 != 0
            val list = if (op.kind == OpKind.BLOCK) SenderList.BLOCKED else SenderList.TRUSTED
            if (!isUserThere) return act(emptyList()) { repo.setOnList(key, list, on) }
            val back =
                if (op.kind == OpKind.BLOCK) {
                    setOn(blocked, trusted, key, on, "lists")
                } else {
                    setOn(trusted, blocked, key, on, "lists")
                }
            act(emptyList(), listOf(back)) { repo.setOnList(key, list, on) }
        }

        OpKind.WORD_RULE -> {
            if (!isUserThere) return
            wordRules += "Zebra"
            repo.addWordRule(listOf("zebra"))
        }

        OpKind.UNDO -> {
            val last = undos.removeLastOrNull() ?: return
            val outcome = repo.undo(last.undo)
            if (!isUserThere) {
                undos.addLast(last)
                return
            }
            if (outcome != DecisionOutcome.DONE) fail("an Undo is not done", "$outcome")
            last.steps.asReversed().forEach { step ->
                if (step.keys.all { lastSet[it] == last.number }) step.revert()
                // An entry put back while its message had another id has no count, and may stay unmatched.
                step.keys.mapNotNull { it.substringBefore(':').toIntOrNull() }.forEach { number ->
                    uids.first { it.number == number }.let { if (!it.isAtDecidedPlace) it.isLoose = true }
                }
            }
        }

        OpKind.OLD_HANDLE -> {
            val (handle, uid) = handles.pick(op.a) ?: return
            val one = live[handle.ref]
            val isSame = one != null && (one.uid.ident == uid.ident || uid in one.uid.mayHaveNoteOf || uid.wasUnread)
            val target =
                if (isSame) {
                    listOf(
                        one to
                            listOf<
                                Pair<
                                    String,
                                    (
                                        Dec,
                                    ) -> Unit,
                                >,
                            >("star" to { it.starred = true }),
                    )
                } else {
                    emptyList()
                }
            var outcome = DecisionOutcome.UNAVAILABLE
            act(target) { repo.setStarred(handle, true).also { outcome = it.outcome } }
            if (outcome == DecisionOutcome.DONE && !isSame) fail("an act lands on another message", "${handle.ref}")
        }

        else -> {
            Unit
        }
    }
}
