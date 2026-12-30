// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.parser.Category

// What a list of a made-up world should show, worked out from the whole world and nothing else.

private val SHOWN_PLACES = setOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)

/** A message of a world, with all that was decided about it. */
@Suppress("LongParameterList") // One value for each thing decided.
internal class Made(
    val message: StoredMessage,
    val sender: Int,
    /** The other participants, of a picture message. */
    val others: List<Int>,
    val listDateMs: Long,
    val bin: Boolean,
    val archived: Boolean,
    val starred: Boolean,
    val marked: Boolean,
) {
    val ref = message.ref

    val chatKey = (others + sender).map(::key).sorted().joinToString("\n")

    /** The category of its row, when it has a row that counts. */
    var category: Category? = null
}

// Where each message is, worked out from the whole world and nothing else.
internal fun placeOf(
    made: Made,
    blocked: Set<Int>,
) = when {
    made.bin -> MessagePlace.BIN
    made.sender in blocked && made.message.box == MessageBox.INBOX -> MessagePlace.BLOCKED
    made.marked -> MessagePlace.SPAM
    made.archived -> MessagePlace.ARCHIVE
    else -> MessagePlace.INBOX
}

internal class Expected(
    all: Collection<Made>,
    private val blocked: Set<Int>,
) {
    private val sorted =
        all
            .filter { it.message.box != MessageBox.DRAFT }
            .sortedWith(
                compareByDescending<Made> { it.listDateMs }
                    .thenByDescending { it.ref.id }
                    .thenBy { it.ref.kind },
            )

    val chatKeys = sorted.map { it.chatKey }.distinct()

    /** The newest message of each chat of [place], of [category] when given, newest first. */
    fun chats(
        place: MessagePlace,
        category: Category? = null,
    ): List<Pair<String, MessageRef>> =
        sorted
            .groupBy { it.chatKey }
            .mapNotNull { (chatKey, messages) ->
                val isShowing = place in SHOWN_PLACES
                val side =
                    messages
                        .firstOrNull { placeOf(it, blocked) in SHOWN_PLACES }
                        ?.let { placeOf(it, blocked) }
                val newest =
                    messages
                        .filter {
                            if (isShowing) {
                                placeOf(it, blocked) in SHOWN_PLACES
                            } else {
                                placeOf(it, blocked) == place
                            }
                        }.firstOrNull { category == null || it.category == category }
                        ?.takeIf { !isShowing || side == place }
                newest?.let { chatKey to it }
            }.sortedBy { sorted.indexOf(it.second) }
            .map { it.first to it.second.ref }

    fun chat(chatKey: String) =
        sorted
            .filter { it.chatKey == chatKey && placeOf(it, blocked) in SHOWN_PLACES }
            .map { it.ref }

    fun starred() = sorted.filter { it.starred && !it.bin }.map { it.ref }
}
