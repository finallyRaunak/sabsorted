// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText

/** The words that say the number after them is the value: `OTP is 4417`, `codes are 1180`. */
internal val STATING_WORDS: Set<String> = LINK_WORDS + "are"

// `4417 is the OTP`, `use 4417 as OTP`, with up to three words before the code word.
private val BEFORE_LINKS: Set<String> = LINK_WORDS + "as"
private const val WORDS_BEFORE_NOUN = 3
private const val CLAUSE_BREAKS = ",;"
private const val DASHES = "-–—"
private const val POSTAL_FIGURES = 6
private const val LINE_ENDERS = ".।"

// Nothing but space and a colon before the number, on a new line, and nothing after it on its line.
private fun MessageText.standsOnOwnLine(
    before: Int,
    code: Candidate,
): Boolean {
    val lead = between(before, code.first)
    val tail = if (code.last + 1 < words.size) between(code.last, code.last + 1) else "\n"
    return '\n' in lead && lead.all { it.isWhitespace() || it == ':' } &&
        '\n' in tail && tail.substringBefore('\n').all { it.isWhitespace() || it in LINE_ENDERS }
}

/** Whether the number stands directly after `is`, `:` and the like. */
internal fun MessageText.isStated(code: Candidate): Boolean {
    val at = code.first
    if (at == 0) return false
    val previous = words[at - 1].takeIf { it.sentence == words[at].sentence }?.text
    return previous in STATING_WORDS || ':' in between(at - 1, at)
}

/**
 * Pairs each code word with the one number it speaks of. The steps run over all words in turn, so
 * that a number goes to the word that states it most plainly, and belongs to that word only.
 */
internal class CodePairing(
    private val text: MessageText,
    private val words: CodeWords,
    private val forms: DirectForms,
    private val weak: WeakNumbers,
    numbers: List<Candidate>,
) {
    private val startingAt = numbers.associateBy { it.first }
    private val endingAt = numbers.associateBy { it.last }
    private val direct = numbers.mapNotNull { code -> forms.nounOf(code)?.let { code to it } }
    private val taken = LinkedHashSet<Candidate>()
    private val spoken = HashSet<CodeWord>()

    // Read once, as every code word looks ahead through them.
    private val clauses = text.clauses()
    private val linked: List<Candidate>
    private val afterColons: List<Candidate>

    init {
        val stated = numbers.filter(text::isStated).sortedBy { it.first }
        val parts = stated.partition { text.words.getOrNull(it.first - 1)?.text in STATING_WORDS }
        linked = parts.first
        afterColons = parts.second
    }

    fun pairs(): Set<Candidate> {
        // 1. Stated after the word, or in a direct form with it.
        step(words.active) { besideAfter(it) ?: directWith(it) }
        // A warned word speaks of the number it states, or of one after a colon later on.
        step(words.warnings) { besideAfter(it) ?: afterColon(it) }
        directWithoutWord()
        // A code on a line of its own: any code word that does not warn, with or without a use word.
        step(words.unwarned, ::onNextLine)
        // 2. `4417 is the OTP`.
        step(words.active, ::statedBefore)
        // 3. `OTP for your trip is 4417`.
        step(words.active, ::statedLater)
        // 4. `4417 OTP for login`.
        step(words.active, ::besideBefore)
        // 5. `for pickup is 4417 and for drop is 1180`: one word, two uses.
        taken.toList().mapNotNull { text.secondUse(it, startingAt) }.forEach(taken::add)
        return taken
    }

    private fun step(
        list: List<CodeWord>,
        find: (CodeWord) -> Candidate?,
    ) {
        for (word in list) {
            val number = if (word in spoken) null else find(word)
            if (number != null) {
                taken.add(number)
                spoken.add(word)
            }
        }
    }

    private fun besideAfter(word: CodeWord): Candidate? {
        val next = word.match.last + 1
        if (!text.sameSentence(word.match.last, next)) return null
        val linked = text.words[next].text in STATING_WORDS
        val number = startingAt[next] ?: startingAt[next + 1].takeIf { linked }
        return number?.takeIf { text.sameSentence(word.match.last, it.first) }.free(taken)
    }

    // `Your code is:` at the end of a line, and the number alone on the next one.
    private fun onNextLine(word: CodeWord): Candidate? {
        var end = word.match.last
        if (text.sameSentence(end, end + 1) && text.words[end + 1].text in LINK_WORDS) end++
        val number = startingAt[end + 1].free(taken)?.takeIf { text.standsOnOwnLine(end, it) } ?: return null
        val postal = number.value.length == POSTAL_FIGURES && words.isBarePin(word)
        val unfit = !word.strong && (weak.needsStatement(number) || isBalance(text, number))
        return number.takeUnless { postal || unfit }
    }

    private fun directWith(word: CodeWord): Candidate? =
        direct.firstOrNull { (code, noun) -> noun in word.match.first..word.match.last && code !in taken }?.first

    // A direct form needs no other word, but a word that is weak without a use word gets one number.
    private fun directWithoutWord() {
        for ((code, noun) in direct) {
            val word = words.all.firstOrNull { noun in it.match.first..it.match.last }
            if (code in taken || word in spoken) continue
            taken.add(code)
            word?.let(spoken::add)
        }
    }

    private fun afterColon(word: CodeWord): Candidate? {
        val last = word.match.last
        var colon = false
        val number =
            (last + 1 until text.words.size)
                .asSequence()
                .takeWhile { text.sameSentence(last, it) }
                .firstNotNullOfOrNull { at ->
                    colon = colon || ':' in text.between(at - 1, at)
                    startingAt[at].free(taken).takeIf { colon }
                }
        return number?.takeUnless { weak.needsStatement(it) || weak.speaksOfAccount(it) }
    }

    private fun statedBefore(word: CodeWord): Candidate? {
        val first = word.match.first
        return (first - 1 downTo first - 1 - WORDS_BEFORE_NOUN)
            .filter { it > 0 && text.sameSentence(first, it) && text.words[it].text in BEFORE_LINKS }
            .firstNotNullOfOrNull { link ->
                endingAt[link - 1]?.takeIf { text.sameSentence(first, it.last) }.free(taken)
            }
    }

    // A number stated later in the clause of the word: after `is` before one after a colon.
    private fun statedLater(word: CodeWord): Candidate? {
        val last = word.match.last
        return linked.firstInClause(clauses, last, taken) ?: afterColons.firstInClause(clauses, last, taken)
    }

    private fun besideBefore(word: CodeWord): Candidate? {
        val first = word.match.first
        val number = endingAt[first - 1].free(taken) ?: return null
        val apart = text.between(first - 1, first).any { it == ':' || it in DASHES }
        return number.takeIf { text.sameSentence(first, it.last) && !apart }
    }
}

// The first number after [last] in its clause that no word has taken. The list is in text order.
private fun Candidate?.free(taken: Set<Candidate>): Candidate? = this?.takeIf { it !in taken }

private fun List<Candidate>.firstInClause(
    clauses: IntArray,
    last: Int,
    taken: Set<Candidate>,
): Candidate? {
    var at = -binarySearch { if (it.first <= last) -1 else 1 } - 1
    while (at < size && clauses[this[at].first] == clauses[last]) {
        if (this[at] !in taken) return this[at]
        at++
    }
    return null
}

// The clause of each word: a sentence, or the part of one between commas.
private fun MessageText.clauses(): IntArray {
    var clause = 0
    return IntArray(words.size) { at ->
        val parted =
            at > 0 &&
                (words[at - 1].sentence != words[at].sentence || between(at - 1, at).any { it in CLAUSE_BREAKS })
        if (parted) clause++
        clause
    }
}

internal fun MessageText.sameSentence(
    word: Int,
    other: Int,
): Boolean = words.getOrNull(other)?.sentence == words[word].sentence
