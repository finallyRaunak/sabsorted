// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/** Which names are domain names (RULE-9). */
internal object DomainNames {
    private const val FILE = "/com/itoolverse/sabsorted/parser/domain-endings.txt"

    // RULE-9 also accepts `example`, which the made-up messages use.
    private val endings: Set<String> by lazy {
        val stream = checkNotNull(DomainNames::class.java.getResourceAsStream(FILE)) { "Missing domain endings" }
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.filterNot { it.startsWith("#") }.mapTo(hashSetOf("example")) { it.trim().lowercase() }
        }
    }

    /**
     * How much of [host], from its start, is a domain name; 0 when none of it is. A word glued on
     * with a missing space, as in `nila.example.Please`, is left off.
     */
    fun domainLength(
        host: String,
        hasPath: Boolean,
    ): Int {
        val labels = host.split('.')
        val wellFormed =
            labels.size > 1 && labels.none { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }
        return when {
            !wellFormed -> 0
            labels[0].equals("www", ignoreCase = true) || isBareDomain(labels, hasPath) -> host.length
            else -> lengthWithoutGlued(labels)
        }
    }

    private fun lengthWithoutGlued(labels: List<String>): Int {
        var kept = labels.size
        while (kept > 2 && isGlued(labels[kept - 1])) kept--
        val rest = labels.subList(0, kept)
        val found = kept < labels.size && isBareDomain(rest, false)
        return if (found) rest.sumOf { it.length } + kept - 1 else 0
    }

    private fun isGlued(label: String): Boolean = isCapitalised(label) || label.lowercase() !in endings

    // A code with a missing space after it, as in `482915.do` or `due.Rs`, must not become a link.
    private fun isBareDomain(
        labels: List<String>,
        hasPath: Boolean,
    ): Boolean {
        val ending = labels.last()
        val before = labels[labels.size - 2]
        val codeLike = before.any(Char::isDigit) && before.none(Char::isLowerCase)
        return ending.lowercase() in endings && !codeLike && (hasPath || !isCapitalised(ending))
    }

    private fun isCapitalised(word: String): Boolean = word[0].isUpperCase() && word.any(Char::isLowerCase)
}
