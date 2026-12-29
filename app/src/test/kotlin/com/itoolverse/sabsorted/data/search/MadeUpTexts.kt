// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Made-up message texts, each with what a person may type to find it.

package com.itoolverse.sabsorted.data.search

import com.itoolverse.sabsorted.parser.formatRupees
import java.util.Locale
import kotlin.random.Random

/** [typed] are searches that each must find [body]: for each thing in it, one of the ways to type that. */
class MadeUpText(
    val body: String,
    val typed: List<String>,
)

private val ENGLISH_WORDS = "your account code rent paid order delivery credited debited hours times balance".split(' ')
private val HINDI_WORDS = listOf("खाता", "किराया", "रुपये", "आपका", "भुगतान", "फ़रवरी", "चाँद", "ज़रूरी", "क्रेडिट")
private val SEPARATORS = listOf(" ", " ", " ", ", ", ". ", "\u200B", "। ", "\n", ": ")

// What is written for a month, and what may be typed for it.
private val MONTHS =
    listOf(
        listOf("Mar", "March", "march", "mar"),
        listOf("March", "mar", "march"),
        listOf("Sept", "sep", "september", "sept"),
        listOf("December", "dec", "december"),
        listOf("दिसम्बर", "दिसंबर", "दिसम्बर", "दिस"),
        listOf("दिसंबर", "दिसम्बर", "दिसंबर"),
        listOf("सितंबर", "सितम्बर", "सित॰"),
        listOf("नवम्बर", "नवंबर"),
        listOf("फरवरी", "फ़रवरी", "फ़र"),
        listOf("जन", "जनवरी"),
        listOf("नव", "नवंबर", "नवम्बर"),
    )

private const val DEVANAGARI_ZERO = '०'

private fun devanagari(text: String) =
    text
        .map { if (it in '0'..'9') DEVANAGARI_ZERO + (it - '0') else it }
        .joinToString("")

private enum class Kind { WORD, AMOUNT, OTHER }

/** One thing in a text: the [ways] to type it, and what else in it must be found. */
private class Made(
    val written: String,
    val ways: List<String>,
    val alsoTyped: List<String> = emptyList(),
    val kind: Kind = Kind.OTHER,
)

/** The same texts for the same [seed]. */
@Suppress("TooManyFunctions") // One for each kind of thing a message holds.
class MadeUpTexts(
    seed: Int,
) {
    private val random = Random(seed)

    fun take(count: Int): List<MadeUpText> = List(count) { one() }

    private fun one(): MadeUpText {
        val body = StringBuilder()
        val typed = mutableListOf<String>()
        val words = mutableListOf<String>()
        val amounts = mutableListOf<String>()
        repeat(random.nextInt(4, 9)) {
            val made =
                when (random.nextInt(8)) {
                    0, 1 -> word()
                    2 -> amount()
                    3 -> mobile()
                    4 -> tollFree()
                    5 -> landline()
                    6 -> date()
                    else -> number()
                }
            if (body.isNotEmpty()) body.append(SEPARATORS.random(random))
            body.append(made.written)
            // One way each: over all the messages every way is tried many times.
            val way = made.ways.random(random)
            typed += way
            typed += made.alsoTyped
            if (made.kind == Kind.WORD) words += way
            if (made.kind == Kind.AMOUNT) amounts += way
        }
        typed += together(words, amounts)
        return MadeUpText(body.toString(), typed)
    }

    // A word and an amount, and now and then another word, typed as one search.
    private fun together(
        words: List<String>,
        amounts: List<String>,
    ): List<String> {
        if (words.isEmpty() || amounts.isEmpty()) return emptyList()
        val two = "${words.random(random)} ${amounts.random(random)}"
        return listOf(two, "${words.random(random)} $two")
    }

    private fun digits(count: Int) = buildString { repeat(count) { append(random.nextInt(10)) } }

    private fun word(): Made =
        if (random.nextBoolean()) {
            val word = ENGLISH_WORDS.random(random)
            val ways = listOf(word, word.uppercase(Locale.ROOT), word.take(3))
            Made(word.replaceFirstChar { it.uppercase() }, ways, kind = Kind.WORD)
        } else {
            val word = HINDI_WORDS.random(random)
            Made(word, listOf(word, word.replace("\u093C", "").replace('\u0901', '\u0902')), kind = Kind.WORD)
        }

    private fun amount(): Made {
        val rupees = random.nextLong(1, if (random.nextBoolean()) 100_000 else 10_000_000)
        val paise = if (random.nextInt(3) == 0) random.nextLong(1, 100) else 0
        val indian = formatRupees(rupees * 100 + paise).removePrefix("₹")
        val plain = indian.replace(",", "")
        val fraction = indian.substringAfter('.', "").let { if (it.isEmpty()) "" else ".$it" }
        val western = String.format(Locale.ROOT, "%,d", rupees) + fraction
        val grouped = listOf(indian, plain, western).random(random)
        val figure = if (paise == 0L && random.nextBoolean()) "$grouped.00" else grouped
        val written = written(figure)
        val marked = written.endsWith("Dr") || written.endsWith("Cr")
        val glued = if (marked) "" else listOf("", "", "credited", "debited", "रुपये").random(random)
        val typed =
            mutableListOf(plain, indian, western, devanagari(plain))
        typed += listOf("₹$indian", "Rs$plain", "Rs.$indian", "INR $western")
        typed += listOf("rs $plain", "$plain rs", "$plain INR", "₹ $plain", "$indian ₹")
        typed += listOf("रु $plain", "रु. $indian", "$plain रु", "रुपये $plain", "$plain रुपये", "$plain रुपए")
        typed += listOf("रु$plain", "${plain}रुपये", "${plain}rs")
        if (paise == 0L) typed += "$plain.00"
        return Made(written + glued, typed, listOfNotNull(glued.ifEmpty { null }), Kind.AMOUNT)
    }

    private fun written(figure: String): String =
        when (random.nextInt(8)) {
            0 -> "Rs $figure"
            1 -> "₹$figure"
            2 -> "Rs$figure"
            3 -> "INR${figure}Dr"
            4 -> "Rs.${figure}Cr"
            5 -> "₹${devanagari(figure)}"
            6 -> "रु $figure"
            else -> "Rs$figure"
        }

    private fun mobile(): Made {
        val number = "${random.nextInt(6, 10)}${digits(9)}"
        val (first, second) = number.take(5) to number.drop(5)
        val forms =
            listOf(
                number,
                "$first $second",
                "$first-$second",
                "+91 $first $second",
                "+91$number",
                "+91-$first-$second",
                "91$number",
                "0$number",
                "(+91) $first $second",
            )
        val label = listOf("", "", "Call", "Ph:", "no.").random(random)
        return Made(label + forms.random(random), forms)
    }

    private fun tollFree(): Made {
        val (middle, last) = digits(3) to digits(4)
        val forms = listOf("1800-$middle-$last", "1800 $middle $last", "1800$middle$last")
        return Made(forms.random(random), forms)
    }

    private fun landline(): Made {
        val area = "${random.nextInt(1, 5)}${random.nextInt(10)}"
        val (first, second) = "${random.nextInt(2, 6)}${digits(3)}" to digits(4)
        val forms =
            listOf(
                "0$area-$first$second",
                "0$area $first $second",
                "0$area$first$second",
                "+91 $area $first $second",
                "(0$area) $first$second",
            )
        return Made(forms.random(random), forms + "+91 $area $first$second")
    }

    private fun date(): Made {
        val month = MONTHS.random(random)
        val day = random.nextInt(1, 29)
        val year = if (random.nextBoolean()) "${random.nextInt(2020, 2031)}" else null
        val isGlued = random.nextBoolean() && month.first().all { it < '\u0900' }
        val dayAndMonth = if (isGlued) "$day${month.first()}" else "$day ${month.first()}"
        val written = listOfNotNull(dayAndMonth, year).joinToString(" ")
        val names = month.drop(1)
        val withYear = year?.let { listOf("${names.random(random)} $it", "$it ${names.random(random)}") }.orEmpty()
        return Made(written, names, listOf(day.toString()) + withYear)
    }

    private fun number(): Made {
        val number = digits(random.nextInt(1, 7))
        return when (random.nextInt(4)) {
            0 -> number.padStart(4, '1').let { Made("XX$it", listOf(it, "XX$it", "xxxx$it")) }
            1 -> digits(12).let { Made(it, listOf(it, devanagari(it))) }
            2 -> Made("${number}hrs", listOf(number), alsoTyped = listOf("hrs"))
            else -> Made(number, listOf(number, devanagari(number)))
        }
    }
}
