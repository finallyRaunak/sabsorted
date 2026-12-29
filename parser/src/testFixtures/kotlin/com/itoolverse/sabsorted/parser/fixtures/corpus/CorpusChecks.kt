// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import java.time.Instant
import java.time.ZoneOffset

// Checks on the message sets themselves. Each returns the problems it finds, naming
// messages only by id, so that a failing test never shows what a message says.

private val header = Regex("[A-Za-z]{2}-([A-Za-z0-9]{3,11})(?:-([PSTG]))?")

// The two ranges that can never be real: see phoneSender and foreignSender.
private val madeUpPhone = Regex("""\+(?:915550\d{6}|447700900\d{3})(?!\d)""")
private val shortCode = Regex("""\d{3,8}""")
private val longDigitRun = Regex("""\p{Nd}{10,}""")

// A host name: labels joined by dots, ending in two or more letters. The name part of a UPI handle is not one.
private val link = Regex("""(?<![A-Za-z0-9.-])(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?![A-Za-z0-9._-]*@)""")

// Common Hindi words in Latin letters. None of them is also an English word.
private val romanHindi =
    Regex(
        """\b(hai|hain|ka|ki|ke|ko|se|aur|nahi|kar|karo|karein|aap|aapka|aapke|aapki|liye|gaya|gayi|gaye|""" +
            """hoga|tak|abhi|kal|aaj|wala|ne|bola|kab|rahi|sirf|daam|bachi|hui|jayega)\b""",
        RegexOption.IGNORE_CASE,
    )

private val DEVANAGARI = '\u0900'..'\u097F'

fun senderKind(sender: String): SenderKind =
    when {
        sender.isBlank() -> SenderKind.UNKNOWN
        madeUpPhone.matches(sender) -> SenderKind.PHONE_NUMBER
        header.matches(sender) -> SenderKind.BUSINESS_HEADER
        shortCode.matches(sender) -> SenderKind.SHORT_CODE
        else -> SenderKind.UNRECOGNISED_HEADER
    }

/** The ending letter of a business header, or null when it has none. */
private fun ending(sender: String): String? =
    header
        .matchEntire(sender)
        ?.groupValues
        ?.get(2)
        ?.ifEmpty { null }

private fun foldDigits(text: String): String =
    text.map { if (it.isDigit()) Character.digit(it, DECIMAL).digitToChar() else it }.joinToString("")

/** True when [code] stands in the body as a whole, together or in two equal halves, in any digits. */
private fun LabelledSms.states(code: String): Boolean {
    val half = code.length / 2
    val halves = "${code.take(half)}[ -]${code.drop(half)}"
    val splits = code.length % 2 == 0 && code.all { it.isDigit() }
    val written = if (splits) "(?:$code|$halves)" else Regex.escape(code)
    val alone = Regex("""(?<![\p{L}\p{N}])(?<!\d[ ,.-])$written(?![\p{L}\p{N}])(?![ ,.-]\d)""")
    return alone.containsMatchIn(foldDigits(sms.body))
}

private fun LabelledSms.kind() = senderKind(sms.sender)

private fun LabelledSms.fromPhone() = kind() == SenderKind.PHONE_NUMBER

private fun LabelledSms.isStranger() = fromPhone() && contact == Contact.NOT_SAVED && !wroteTo

private fun LabelledSms.fromAbroad() = fromPhone() && sms.sender.startsWith("+44")

private fun LabelledSms.says(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(sms.body)

private fun LabelledSms.senderCode() =
    header
        .matchEntire(sms.sender)
        ?.groupValues
        ?.get(1)

private fun problemsIn(
    messages: List<LabelledSms>,
    what: String,
    isBad: (LabelledSms) -> Boolean,
): List<String> = messages.filter(isBad).map { "${it.id}: $what" }

private fun <K> repeated(
    messages: List<LabelledSms>,
    what: String,
    key: (LabelledSms) -> K,
): List<String> =
    messages
        .groupBy(key)
        .values
        .filter { it.size > 1 }
        .map { same -> "$what: ${same.joinToString { it.id }}" }

private fun hasUnknownSender(
    message: LabelledSms,
    brands: BrandList,
): Boolean {
    val sender = message.sms.sender
    return when (message.kind()) {
        SenderKind.BUSINESS_HEADER -> message.senderCode() !in brands.codes
        SenderKind.SHORT_CODE, SenderKind.UNRECOGNISED_HEADER -> sender !in brands.otherSenders
        SenderKind.PHONE_NUMBER, SenderKind.UNKNOWN -> false
    }
}

private fun showsContent(message: LabelledSms): Boolean {
    val shown = "$message ${message.sms} ${message.expected}"
    val content =
        listOfNotNull(message.sms.body, message.sms.sender, message.expected.payee) + message.expected.codes
    return content.any { it.length >= SHORTEST_CONTENT && it in shown }
}

/** Faults in single messages, and ids or bodies used twice. */
fun contentProblems(
    set: String,
    messages: List<LabelledSms>,
    brands: BrandList,
): List<String> {
    val categories = ExpectedCategory.entries.joinToString("|") { it.name.lowercase() }
    val id = Regex("$set-($categories|$EVERYDAY)-\\d{3}")
    return repeated(messages, "same id") { it.id } +
        repeated(messages, "same body") { it.sms.body } +
        problemsIn(messages, "id has the wrong form") {
            id.matchEntire(it.id)?.groupValues?.get(1) !in setOf(it.category.name.lowercase(), EVERYDAY)
        } +
        problemsIn(messages, "blank body") { it.sms.body.isBlank() } +
        problemsIn(messages, "an expected code is not in the body") { message ->
            message.expected.codes.any { !message.states(it) }
        } +
        problemsIn(messages, "ten or more digits together") {
            longDigitRun.containsMatchIn(it.sms.body.replace(madeUpPhone, ""))
        } +
        problemsIn(messages, "a link does not end in .example") { message ->
            link.findAll(message.sms.body).any { !it.value.endsWith(".example") }
        } +
        problemsIn(messages, "sender is not a made-up one") { hasUnknownSender(it, brands) } +
        problemsIn(messages, "content shows in toString", ::showsContent) +
        problemsIn(messages, "has a code, but is not protected") {
            it.expected.codes.isNotEmpty() && !it.expected.codeProtected
        } +
        // Only a number known to be a stranger may be put in spam, and never a message with a code.
        problemsIn(messages, "may be spam, but must not be") {
            it.expected.mayBeSpam && (!it.isStranger() || it.expected.codeProtected)
        } +
        // An advert or a scam from an ordinary number is a message from a person, until it is spam.
        problemsIn(messages, "may be spam, but is not in People") {
            it.expected.mayBeSpam && it.category != ExpectedCategory.PEOPLE
        } +
        problemsIn(messages, "an offer from a phone number") {
            it.category == ExpectedCategory.OFFERS && it.fromPhone()
        } +
        problemsIn(messages, "labelled Hindi, with no Devanagari letter") { message ->
            message.language == Language.HINDI &&
                message.sms.body.none { it.isLetter() && it in DEVANAGARI }
        } +
        problemsIn(messages, "labelled Hinglish, with no Hindi word") {
            it.language == Language.HINGLISH && !romanHindi.containsMatchIn(it.sms.body)
        }
}

/** Gaps in category by language, sender kinds and header endings. */
fun coverageProblems(
    messages: List<LabelledSms>,
    perCell: Int,
): List<String> {
    val cells =
        ExpectedCategory.entries.flatMap { category ->
            (Language.entries - Language.OTHER).mapNotNull { language ->
                val count = messages.count { it.category == category && it.language == language }
                "$category in $language has $count, needs $perCell".takeIf { count < perCell }
            }
        }
    val kinds = (SenderKind.entries - messages.map { it.kind() }.toSet()).map { "no sender of kind $it" }
    val present =
        messages
            .filter { it.kind() == SenderKind.BUSINESS_HEADER }
            .map { ending(it.sms.sender) }
            .toSet()
    val endings = (listOf("P", "S", "T", "G", null) - present).map { "no header with ending ${it ?: "none"}" }
    return cells + kinds + endings
}

/** Hard cases that a set does not hold. */
fun missingCases(
    messages: List<LabelledSms>,
    brands: BrandList,
): List<String> {
    val namesABank: Pair<String, (LabelledSms) -> Boolean> =
        "scam from a phone number that names a bank" to { message ->
            message.fromPhone() && message.expected.suspicious && message.expected.mayBeSpam &&
                brands.banks.any { bank -> bank.names.any { it in message.sms.body } }
        }
    return (hardCases + namesABank)
        .filterNot { (_, holds) -> messages.any(holds) }
        .map { (name, _) -> "missing: $name" }
}

/** Cases that depend on what the phone knows about the sender, or on a code that cannot be read. */
fun missingScenarios(messages: List<LabelledSms>): List<String> =
    scenarios.filterNot { (_, holds) -> messages.any(holds) }.map { (name, _) -> "missing: $name" }

/**
 * Fails unless [minBanks] banks send every kind of alert. Names the kinds that a bank lacks.
 * A bank that sends anything in [alreadyCovered] does not count.
 */
fun bankProblems(
    messages: List<LabelledSms>,
    brands: BrandList,
    minBanks: Int,
    alreadyCovered: List<LabelledSms> = emptyList(),
): List<String> {
    val sent =
        brands.banks.associate { bank ->
            bank.code to messages.filter { it.senderCode() == bank.code }.mapNotNull { it.alert }.toSet()
        }
    val lacking =
        sent
            .filterValues { it.isNotEmpty() && it.size < BankAlert.entries.size }
            .map { (code, alerts) -> "$code lacks ${(BankAlert.entries - alerts).joinToString()}" }
    val known = alreadyCovered.mapNotNull { it.senderCode() }.toSet()
    val full = sent.count { (code, alerts) -> code !in known && alerts.size == BankAlert.entries.size }
    val which = if (known.isEmpty()) "banks" else "further banks"
    return lacking + listOfNotNull("$full $which send every alert, needs $minBanks".takeIf { full < minBanks })
}

/** Wording shared by two sets: a family name, or a body that differs only in digits and names. */
fun overlapProblems(
    first: List<LabelledSms>,
    second: List<LabelledSms>,
    brands: BrandList,
): List<String> {
    val names = brands.names.sortedByDescending { it.length }

    fun skeleton(message: LabelledSms): String {
        val unnamed = names.fold(message.sms.body) { body, name -> body.replace(name, "", ignoreCase = true) }
        val words = unnamed.lowercase().filter { it.isLetter() }
        // A body with no words, such as a lone dot, is compared as it is.
        return words.ifEmpty { message.sms.body }
    }
    val shapes = first.map { it.shape }.toSet()
    val bodies = first.associateBy(::skeleton)
    return problemsIn(second, "wording family is in both sets") { it.shape in shapes } +
        second.mapNotNull { message -> bodies[skeleton(message)]?.let { "${message.id}: same wording as ${it.id}" } }
}

private fun LabelledSms.hasIn(script: Character.UnicodeScript) =
    sms.body.any { Character.UnicodeScript.of(it.code) == script }

private val hardCases: List<Pair<String, (LabelledSms) -> Boolean>> =
    listOf(
        "code message with an amount" to { it.category == ExpectedCategory.OTP && it.expected.amountPaise != null },
        "two codes in one message" to { it.expected.codes.size > 1 },
        "order number that looks like a code" to {
            it.category == ExpectedCategory.ORDERS && it.expected.codes.isEmpty() &&
                Regex("""(?<!\d)\d{6}(?!\d)""").containsMatchIn(it.sms.body)
        },
        "Devanagari digits" to { message -> message.sms.body.any { it in '०'..'९' } },
        "lakh amount" to { (it.expected.amountPaise ?: 0) in paise("100000") until paise("10000000") },
        "crore amount" to { (it.expected.amountPaise ?: 0) >= paise("10000000") },
        "payment with no payee" to {
            it.category == ExpectedCategory.MONEY && it.expected.transactionDate != null && it.expected.payee == null
        },
        "transaction date before the arrival date" to {
            val stated = it.expected.transactionDate
            stated != null && Instant
                .ofEpochMilli(it.sms.receivedAtMillis)
                .atZone(ZoneOffset.UTC)
                .toLocalDate() > stated
        },
        "available limit stated" to { "limit" in it.sms.body.lowercase() && it.category == ExpectedCategory.MONEY },
        "government notice" to { ending(it.sms.sender) == "G" && it.category == ExpectedCategory.GENERAL },
        "government notice in a third script" to {
            ending(it.sms.sender) == "G" && it.language == Language.OTHER &&
                (it.hasIn(Character.UnicodeScript.BENGALI) || it.hasIn(Character.UnicodeScript.TAMIL))
        },
        "ticket from a phone number" to {
            it.fromPhone() && it.category == ExpectedCategory.ORDERS && it.says("ticket|pnr|टिकट|पीएनआर")
        },
        "genuine bank message with a link" to {
            it.category == ExpectedCategory.MONEY && !it.expected.suspicious &&
                it.kind() == SenderKind.BUSINESS_HEADER && ".example" in it.sms.body
        },
        "personal message with a number" to { message ->
            message.category == ExpectedCategory.PEOPLE && message.sms.body.any { it.isDigit() }
        },
        "empty-looking body" to { message -> message.sms.body.none { it.isLetterOrDigit() } },
        "very long body" to { it.sms.body.length > VERY_LONG },
        "refund started" to {
            it.category == ExpectedCategory.ORDERS && it.says("refund|रिफंड") && it.says("initiated|started|शुरू|shuru")
        },
        "refund finished" to {
            it.category == ExpectedCategory.ORDERS && it.says("refund|रिफंड") &&
                it.says("credited|complete|पूरा|जमा हो|aa gaya|mil gaya") &&
                !it.says("\\bwill\\b|जाएगा|आएँगे|आएगा|jayega|hoga")
        },
        "promotion inside a service message" to {
            ending(it.sms.sender) == "S" && it.category != ExpectedCategory.OFFERS &&
                it.says("% off|% back|cashback|% की छूट|% ki chhoot")
        },
        "card spend with no limit stated" to {
            it.alert == BankAlert.CARD_SPEND && !it.says("limit|lmt|लिमिट|सीमा")
        },
        "personal message from a foreign number" to {
            it.fromAbroad() && it.category == ExpectedCategory.PEOPLE && !it.expected.mayBeSpam
        },
        "business message from a foreign number" to {
            it.fromAbroad() && it.category != ExpectedCategory.PEOPLE
        },
        "meeting link from an unsaved number" to {
            it.ordinary() && ".example" in it.sms.body && it.says("\\b(join|meet|meeting|stand-up|review)\\b")
        },
        "bank details asked for salary" to { it.ordinary() && it.says("bank") && it.says("salary|वेतन|tankhwah") },
        "prize from an unsaved number that is not a scam" to { it.ordinary() && it.says("prize|इनाम|inaam") },
        "power cut notice from an unsaved number" to { it.ordinary() && it.says("power|बिजली|bijli") },
        "price quoted by an unsaved number" to {
            it.ordinary() && it.expected.amountPaise != null && it.says("will cost|quote|estimate|lagega|लगेगा")
        },
        "Sale or Deal in a shop name" to {
            it.category == ExpectedCategory.MONEY && it.expected.payee?.contains(Regex("Sale|Deal")) == true
        },
        "job offer letter" to {
            it.category == ExpectedCategory.GENERAL &&
                it.says(
                    "offer letter|job offer|offer you",
                )
        },
        "sale deed" to { it.category == ExpectedCategory.GENERAL && it.says("sale deed") },
        "code at the end of a long description" to { message ->
            message.sms.body.length > LONG_DESCRIPTION &&
                message.expected.codes.any {
                    message.sms.body
                        .trimEnd('.', '।')
                        .endsWith(it)
                }
        },
        "code of letters and digits" to { message ->
            message.expected.codes.any { code -> code.any(Char::isLetter) && code.any(Char::isDigit) }
        },
        "is your code" to { it.category == ExpectedCategory.OTP && it.says("\\d is your [^.]*code") },
        "Your PIN is" to { it.category == ExpectedCategory.OTP && it.says("your pin is") },
        "Use to verify" to { it.category == ExpectedCategory.OTP && it.says("use \\S+ to verify") },
        "pickup code" to { it.category == ExpectedCategory.OTP && it.says("pickup code") },
        "code with a prefix letter" to { it.category == ExpectedCategory.OTP && it.says("\\b[A-Z]-\\d{4,8}") },
        "plain Hindi code sentence" to {
            it.category == ExpectedCategory.OTP && it.says("कोड") && !it.says("ओटीपी|सत्यापन")
        },
        "block word with last digits and no code" to {
            it.category == ExpectedCategory.MONEY && it.expected.codes.isEmpty() &&
                it.says("block") && it.says("otp|ओटीपी")
        },
    )

private val scenarios: List<Pair<String, (LabelledSms) -> Boolean>> =
    listOf(
        "code from a saved contact" to {
            it.contact == Contact.SAVED && it.category == ExpectedCategory.PEOPLE && it.expected.codes.isNotEmpty()
        },
        "scam wording with contacts unknown" to {
            it.contact == Contact.UNKNOWN && it.fromPhone() && it.expected.suspicious && !it.expected.mayBeSpam
        },
        "scam wording from a number the person wrote to" to {
            it.wroteTo && it.fromPhone() && it.contact == Contact.NOT_SAVED && !it.expected.mayBeSpam &&
                ".example" in it.sms.body
        },
        "clear code wording with no readable code" to {
            it.expected.codeProtected && it.expected.codes.isEmpty()
        },
    )

/** From a phone number, and nothing about it is spam. */
private fun LabelledSms.ordinary() =
    fromPhone() && contact == Contact.NOT_SAVED && category == ExpectedCategory.PEOPLE && !expected.mayBeSpam

private const val DECIMAL = 10
private const val SHORTEST_CONTENT = 4
private const val VERY_LONG = 600
private const val LONG_DESCRIPTION = 90
