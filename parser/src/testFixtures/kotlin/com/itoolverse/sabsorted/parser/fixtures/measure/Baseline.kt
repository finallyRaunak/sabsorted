// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The counts of an earlier run of the same set, that later runs must not exceed (RULE-56, RULE-57).

package com.itoolverse.sabsorted.parser.fixtures.measure

private const val PRACTICE = "practice"

// Never allowed, whatever the baseline says (RULE-57, ranks 1 and 5).
private val NEVER = listOf(Mistake.REAL_IN_SPAM, Mistake.BRAND_ON_PHONE)

// Not allowed in the practice set either (rank 2).
private val NEVER_IN_PRACTICE = listOf(Mistake.CODE_MISSED, Mistake.WRONG_CODE)

/** One `name = count` line for each count. */
fun baselineText(counts: Map<String, Int>): String = counts.entries.joinToString("") { "${it.key} = ${it.value}\n" }

fun readBaseline(text: String): Map<String, Int> =
    text
        .lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line ->
            val (name, count) = line.split('=', limit = 2)
            name.trim() to count.trim().toInt()
        }

/** What is worse than [baseline], the baseline of the same set, or is not allowed at all. */
fun problemsAgainst(
    baseline: Map<String, Int>,
    now: Measurement,
): List<String> {
    val never = if (now.set == PRACTICE) NEVER + NEVER_IN_PRACTICE else NEVER
    val forbidden = never.map { "${it.key}.$ALL" to it }.toMap()
    return now.counts().mapNotNull { (name, count) ->
        val allowed = baseline[name] ?: 0
        val ids = now.ids(name).distinct().joinToString()
        when {
            count > 0 && name in forbidden -> "$name: $count, none is allowed: $ids"

            // Said once above, for all languages together.
            count > 0 && forbidden.values.any { name.startsWith("${it.key}.") } -> null

            count > allowed -> "$name: $count, the baseline has $allowed: $ids"

            else -> null
        }
    }
}
