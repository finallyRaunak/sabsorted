// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures

import java.util.concurrent.atomic.AtomicInteger

/** A message invented for a test. Build one with [madeUpSms]; never copy a real SMS into it. */
class MadeUpSms(
    val sender: String,
    val body: String,
    val receivedAtMillis: Long,
    val simSlot: Int,
) {
    // Test failures and logs must not show message content, here as in the app.
    override fun toString(): String = "MadeUpSms(content hidden)"
}

/** The suffix letter of an Indian business sender header. */
enum class SenderType(
    val suffix: Char,
) {
    PROMOTIONAL('P'),
    SERVICE('S'),
    TRANSACTIONAL('T'),
    GOVERNMENT('G'),
}

class MadeUpSmsBuilder {
    var sender: String = businessSender("DEMOCO", SenderType.SERVICE)
    var body: String = "Made-up test message."
    var receivedAtMillis: Long = NEW_YEAR_2026_UTC
    var simSlot: Int = 0

    private val markers = mutableListOf<String>()

    /**
     * Returns a new word that occurs in no other message and adds it to the end of the body,
     * whether [body] is set before or after this call. Search tests look for it.
     * It is letters only, so nothing that reads the message can take it for a code or an amount.
     */
    fun marker(): String = ("zq" + letters(nextMarker.incrementAndGet())).also(markers::add)

    // The number in base 26, written with a to z and padded to a fixed width, so no marker contains another.
    private fun letters(number: Int): String {
        var rest = number
        val word = CharArray(MARKER_LETTERS)
        for (position in word.indices.reversed()) {
            word[position] = 'a' + rest % ALPHABET
            rest /= ALPHABET
        }
        return String(word)
    }

    fun build(): MadeUpSms =
        MadeUpSms(
            sender = sender,
            body = (listOf(body) + markers).joinToString(" "),
            receivedAtMillis = receivedAtMillis,
            simSlot = simSlot,
        )

    private companion object {
        const val NEW_YEAR_2026_UTC = 1_767_225_600_000
        const val MARKER_LETTERS = 6
        const val ALPHABET = 26
        val nextMarker = AtomicInteger()
    }
}

fun madeUpSms(block: MadeUpSmsBuilder.() -> Unit = {}): MadeUpSms = MadeUpSmsBuilder().apply(block).build()

/**
 * A business header such as `AX-DEMOCO-T`. The code may be all digits.
 * A null [type] gives the older form with no ending, such as `AX-DEMOCO`.
 */
fun businessSender(
    code: String,
    type: SenderType?,
    prefix: String = "AX",
): String = listOfNotNull(prefix, code, type?.suffix?.toString()).joinToString("-")

private const val LAST_PHONE_SENDER = 99_999
private const val SUBSCRIBER_DIGITS = 6

/** The [n]th made-up phone number, for [n] from 0 to 99999. */
fun phoneSender(n: Int): String {
    require(n in 0..LAST_PHONE_SENDER) { "Phone sender index out of range" }
    // Never a valid number: Indian mobiles do not start with 5, and a landline's local part does not start with 0.
    return "+915550" + n.toString().padStart(SUBSCRIBER_DIGITS, '0')
}

private const val LAST_FOREIGN_SENDER = 999
private const val DRAMA_DIGITS = 3

/**
 * The [n]th made-up foreign number, for [n] from 0 to 999. It is in the mobile range that the UK
 * regulator keeps for drama, so it can never be real.
 * See [Ofcom's numbers for drama](https://www.ofcom.org.uk/phones-and-broadband/phone-numbers/numbers-for-drama).
 */
fun foreignSender(n: Int): String {
    require(n in 0..LAST_FOREIGN_SENDER) { "Foreign sender index out of range" }
    return "+447700900" + n.toString().padStart(DRAMA_DIGITS, '0')
}
