// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What an earlier run of the same set counted, that later runs must not exceed (RULE-56, RULE-57).

package com.itoolverse.sabsorted.parser.fixtures.measure

private const val PRACTICE = "practice"
private const val MESSAGES = "messages"

// Never allowed, whatever the baseline says (RULE-57, ranks 1 and 5).
private val NEVER = listOf(Mistake.REAL_IN_SPAM, Mistake.BRAND_WRONG_SENDER, Mistake.BRAND_ON_PHONE)

// Not allowed in the practice set either (rank 2).
private val NEVER_IN_PRACTICE =
    listOf(Mistake.CODE_MISSED, Mistake.QUICK_CODE_MISSED, Mistake.WRONG_CODE, Mistake.QUICK_WRONG_CODE)

/** The number of messages, each count, and the ids behind it where they may be kept. */
class Baseline(
    val messages: Int?,
    val counts: Map<String, Int>,
    val ids: Map<String, List<String>>,
)

/** A `name = count` line for each count, with its ids after a `|`. */
fun baselineText(measured: Measurement): String =
    buildString {
        appendLine("$MESSAGES = ${measured.messages.size}")
        measured.runs.forEach { (run, counted) ->
            counted.counts().forEach { (name, count) ->
                append("$run.$name = $count")
                if (measured.showIds && count > 0) append(" | ${counted.ids(name).joinToString(" ")}")
                appendLine()
            }
        }
    }

fun readBaseline(text: String): Baseline {
    val counts = mutableMapOf<String, Int>()
    val ids = mutableMapOf<String, List<String>>()
    var messages: Int? = null
    text
        .lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .forEach { line ->
            val name = line.substringBefore('=').trim()
            val rest = line.substringAfter('=')
            val count = rest.substringBefore('|').trim().toInt()
            if (name == MESSAGES) messages = count else counts[name] = count
            if ('|' in rest) ids[name] = rest.substringAfter('|').trim().split(' ')
        }
    return Baseline(messages, counts, ids)
}

/** What the last line of a report says must be zero. */
internal fun mustBeZero(measured: Measurement): List<Mistake> =
    if (measured.set == PRACTICE) NEVER + NEVER_IN_PRACTICE else NEVER

/** What is worse than [baseline], the baseline of the same set, or is not allowed at all. */
fun problemsAgainst(
    baseline: Baseline?,
    now: Measurement,
): List<String> {
    if (now.messages.isEmpty()) return listOf("the set has no messages")
    val size = now.messages.size
    val changed =
        listOfNotNull(
            baseline
                ?.takeIf { it.messages != size }
                ?.let { "the set has $size messages, the baseline ${it.messages ?: "no number"}" },
        )
    return changed + now.runs.flatMap { (run, counted) -> problemsIn(run, counted, baseline, now) }
}

/** What has gone since [baseline], so that it can be brought up to date. Never a failure. */
fun betterThan(
    baseline: Baseline,
    now: Measurement,
): List<String> =
    now.runs.flatMap { (run, counted) ->
        counted.counts().keys.filter { it.endsWith(".$ALL") }.mapNotNull { name ->
            val full = "$run.$name"
            val before = baseline.ids[full].takeIf { now.showIds }
            val gone = before?.let { without(it, counted.ids(name)) }.orEmpty()
            val fewer = counted.ids(name).size < (baseline.counts[full] ?: 0)
            "$full: better than the baseline, update it${listed(gone, now)}".takeIf { fewer || gone.isNotEmpty() }
        }
    }

private fun problemsIn(
    run: String,
    counted: Run,
    baseline: Baseline?,
    now: Measurement,
): List<String> {
    val forbidden = mustBeZero(now).map { "${it.key}.$ALL" }.toSet()
    // A count for one language says nothing new once the count for all of them has been named.
    val named = mutableSetOf<String>()
    return counted.counts().mapNotNull { (name, count) ->
        val all = "${name.substringBeforeLast('.')}.$ALL"
        val full = "$run.$name"
        val problem =
            when {
                all in forbidden -> {
                    "$full: $count, none is allowed${listed(counted.ids(name), now)}"
                        .takeIf { name == all && count > 0 }
                }

                baseline == null || (name != all && all in named) -> {
                    null
                }

                else -> {
                    worse(full, counted.ids(name), baseline, now)
                }
            }
        if (problem != null) named.add(name)
        problem
    }
}

private fun worse(
    name: String,
    ids: List<String>,
    baseline: Baseline,
    now: Measurement,
): String? {
    val allowed = baseline.counts[name] ?: 0
    // The same number can hide one mistake mended and another made.
    val before = baseline.ids[name].takeIf { now.showIds && name.endsWith(".$ALL") }
    val new = before?.let { without(ids, it) }.orEmpty()
    return when {
        ids.size > allowed -> "$name: ${ids.size}, the baseline has $allowed${listed(ids, now)}"
        new.isNotEmpty() -> "$name: new against the baseline${listed(new, now)}"
        else -> null
    }
}

// Each id as often as it is in [ids] more than in [other].
private fun without(
    ids: List<String>,
    other: List<String>,
): List<String> {
    val left = other.toMutableList()
    return ids.filterNot(left::remove)
}

private fun listed(
    ids: List<String>,
    measured: Measurement,
): String = if (!measured.showIds || ids.isEmpty()) "" else ": ${ids.distinct().joinToString()}"
