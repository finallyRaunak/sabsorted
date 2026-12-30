// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Whatever a step throws is a failure to tell; all messages here are made up.
@file:Suppress(
    "LongMethod",
    "CyclomaticComplexMethod",
    "ReturnCount",
    "TooGenericExceptionCaught",
    "SwallowedException",
    "NestedBlockDepth",
    "LoopWithTooManyJumpStatements",
)

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.repository.ListUnavailable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import kotlin.random.Random

/** What went wrong and after which step, or null. */
internal fun run(
    seed: Int,
    ops: List<Op>,
    withDump: Boolean = false,
): Pair<Int, Wrong>? {
    val root = Files.createTempDirectory("seq").toFile()
    val app = SequenceApp(root, isWatched = seed % 4 == 3, Random(seed))
    try {
        app.open()
        ops.forEachIndexed { index, op ->
            try {
                runBlocking {
                    withTimeoutOrNull(LIMIT_MS) {
                        app.step(op)
                        app.checkSoon()
                        app.checkAlerted()
                        true
                    } ?: throw Wrong("a step hangs", "$op")
                }
            } catch (wrong: Wrong) {
                if (withDump) return index to Wrong(wrong.rule, wrong.message + "\n" + runBlocking { app.dump() })
                return index to wrong
            } catch (unavailable: ListUnavailable) {
                // Only while user.db is refused: check() says so otherwise.
                if (app.isUserThere) return index to Wrong("a list is unavailable", "in $op")
            } catch (thrown: Exception) {
                val at = thrown.stackTrace.filter { "sabsorted" in it.className }.take(6)
                return index to Wrong("thrown ${thrown.javaClass.simpleName}", "${thrown.message} at $at")
            }
        }
        return null
    } finally {
        runCatching { app.close() }
        root.deleteRecursively()
    }
}

/** Drops steps while the same rule still breaks. */
internal fun shrink(
    seed: Int,
    all: List<Op>,
    rule: String,
): List<Op> {
    var ops = all
    var size = ops.size / 2
    while (size >= 1) {
        var at = 0
        while (at < ops.size) {
            val fewer = ops.filterIndexed { index, _ -> index !in at until at + size }
            val found = run(seed, fewer)
            if (found?.second?.rule == rule) ops = fewer.take(found.first + 1) else at += size
        }
        size /= 2
    }
    return ops
}
