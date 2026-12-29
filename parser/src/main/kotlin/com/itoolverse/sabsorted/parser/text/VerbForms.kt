// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/** The short forms of RULE-62, spelled out. */
internal object VerbForms {
    // `िए` and `िये` are how `इए` is written after a consonant, as in `डालिए`.
    private val DEVANAGARI_ENDINGS =
        "ा ी े ें ो ों ेगा ेगी ेंगे ेंगी ना ने या यी ये एं ओ इए िए िये एगा एगी एंगे एंगी".split(" ")
    private val LATIN_ENDINGS =
        "a i e ein en o ega egi enge engi iye na ne ya yi ye yein yega yegi yenge".split(" ")
    private val DEVANAGARI_PAST = "ा ी े".split(" ")
    private val LATIN_PAST = "a i e".split(" ")

    // Each name stands for one position, `wala` for two.
    private val NAMED: Map<String, List<String>> =
        mapOf(
            "hua" to listOf("हुआ हुई हुए hua hui hue"),
            "gaya" to listOf("गया गई गए गये gaya gayi gaye"),
            "hoga" to listOf("होगा होगी होंगे होंगी hoga hogi honge"),
            "jayega" to listOf("जाएगा जाएगी जाएंगे जाएंगी jayega jayegi jayenge"),
            "wala" to listOf("होने hone", "वाला वाली वाले wala wali wale"),
            "karein" to listOf("करें करे करो कीजिए करिए करना karein karen kare karo kijiye kariye karna"),
            "dein" to listOf("दें दीजिए दीजिये दो dein den dijiye do"),
        )

    /**
     * The words that one part of an entry stands for, one set for each word it takes.
     * The part must be folded and lower case.
     *
     * @throws IllegalArgumentException for a name or a stem that RULE-62 does not have.
     */
    fun positions(part: String): List<Set<String>> =
        when {
            part.endsWith("~") -> {
                val stem = stem(part.dropLast(1))
                listOf(forms(stem, DEVANAGARI_ENDINGS, LATIN_ENDINGS) + stem)
            }

            part.endsWith("{past}") -> {
                listOf(forms(stem(part.removeSuffix("{past}")), DEVANAGARI_PAST, LATIN_PAST))
            }

            part.startsWith("{") && part.endsWith("}") -> {
                val words = requireNotNull(NAMED[part.substring(1, part.length - 1)]) { "Unknown form $part" }
                words.map { position -> position.split(" ").map(::folded).toSet() }
            }

            else -> {
                require(part.none { it == '{' || it == '}' || it == '~' }) { "Misplaced form $part" }
                listOf(setOf(part))
            }
        }

    private fun stem(stem: String): String {
        require(stem.isNotEmpty() && stem.none { it == '{' || it == '}' || it == '~' }) { "Not a stem: $stem" }
        return stem
    }

    private fun forms(
        stem: String,
        devanagari: List<String>,
        latin: List<String>,
    ): Set<String> {
        val endings = if (stem.last() in 'a'..'z') latin else devanagari
        return endings.map { stem + folded(it) }.toSet()
    }

    private fun folded(word: String): String = TextFolding.fold(word)
}
