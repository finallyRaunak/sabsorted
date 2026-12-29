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

    fun isDomain(
        host: String,
        hasPath: Boolean,
    ): Boolean {
        val labels = host.split('.')
        val wellFormed =
            labels.size > 1 && labels.none { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }
        return wellFormed && (labels[0].equals("www", ignoreCase = true) || isListed(labels, hasPath))
    }

    // A missing space, as in `482915.Do` or `due.Rs`, must not turn a code into part of a link.
    private fun isListed(
        labels: List<String>,
        hasPath: Boolean,
    ): Boolean {
        val ending = labels.last()
        val missingSpace = labels[labels.size - 2].all(Char::isDigit) || isCapitalised(ending)
        return ending.lowercase() in endings && (hasPath || !missingSpace)
    }

    private fun isCapitalised(word: String): Boolean = word[0].isUpperCase() && word.any(Char::isLowerCase)
}
