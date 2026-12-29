// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The two checks of a message's content: the fingerprint finds candidates (DATA-9), the exact print
// decides (DATA-42). Both are stored, so a change to what goes into them needs a new PRINT_RECIPE.

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.model.isIncoming
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

const val PRINT_RECIPE = 1

private const val MILLIS = 1_000L
private const val SHORTENED_DIGITS = 10
private const val NUMBER_MARKS = " +-()"
private const val TEXT_TYPE = "text/plain"
private const val LAYOUT_TYPE = "application/smil"

// The index is unique, and the rest keeps the prints steady if a reader ever gives one twice.
private val PART_ORDER =
    compareBy<StoredPart>({ it.index }, { it.contentType }, { it.sha256 }, { it.text }, { it.byteLength })

/** A print can be tried against guessed content, so it is not shown either. */
class Prints(
    val fingerprint: String,
    val exact: String,
) {
    override fun toString() = "Prints(hidden)"
}

fun printsOf(
    message: StoredMessage,
    ownNumbers: OwnNumbers = OwnNumbers(),
): Prints = Prints(fingerprintOf(message), exactPrintOf(message, ownNumbers))

private fun fingerprintOf(message: StoredMessage): String {
    val print = Print()
    print.number(PRINT_RECIPE.toLong())
    print.text(direction(message))
    print.list(fingerprintAddresses(message)) { text(it) }
    // A picture message's date is in whole seconds already.
    print.number(Math.floorDiv(message.dateMs, MILLIS))
    val notice = message.notice
    if (notice != null) {
        print.text("notice")
        print.text(notice.transactionId)
        print.number(notice.size)
    } else {
        print.text("content")
        print.text(textOf(message))
        print.list(attachments(message)) {
            text(it.contentType)
            number(it.byteLength)
            text(it.sha256)
        }
    }
    return print.done()
}

private fun exactPrintOf(
    message: StoredMessage,
    ownNumbers: OwnNumbers,
): String {
    val print = Print()
    print.number(PRINT_RECIPE.toLong())
    print.text(message.ref.kind.name)
    print.text(direction(message))
    print.list(exactParties(message, ownNumbers)) {
        text(it.role.name)
        text(it.address)
    }
    print.number(message.dateMs)
    print.text(textOf(message))
    if (message.ref.kind == MessageKind.MMS) {
        print.text(message.subject)
        print.list(message.parts.sortedWith(PART_ORDER)) {
            text(it.contentType)
            text(it.text)
            number(it.byteLength)
            text(it.sha256)
            // Content that cannot be read proves nothing, so such a message equals only itself.
            if (it.text == null && it.sha256 == null) number(message.ref.id)
        }
        message.notice?.let {
            print.text("notice")
            print.text(it.transactionId)
            print.text(it.contentLocation)
            print.number(it.size)
        }
    }
    return print.done()
}

private fun direction(message: StoredMessage) = if (message.box.isIncoming) "in" else "out"

private fun fingerprintAddresses(message: StoredMessage): List<String> {
    val parties =
        when {
            message.ref.kind == MessageKind.SMS -> message.parties
            message.box.isIncoming -> message.parties.filter { it.role == PartyRole.FROM }
            else -> message.parties.filter { it.role != PartyRole.FROM }
        }
    return parties.map { addressForm(it.address) }.sorted()
}

// This phone is left out of a picture message, because tools write its number in different ways.
// The From of a received one is kept whatever it is: it is the sender.
private fun exactParties(
    message: StoredMessage,
    ownNumbers: OwnNumbers,
) = if (message.ref.kind == MessageKind.SMS) {
    message.parties
} else {
    message.parties
        .filter {
            val from = it.role == PartyRole.FROM
            if (from) message.box.isIncoming else !ownNumbers.isOwn(it.address)
        }.sortedWith(compareBy({ it.role }, { it.address }))
}

// For fingerprints only; a key never shortens a number.
private fun addressForm(address: String): String =
    if (address.all { it in '0'..'9' || it in NUMBER_MARKS }) {
        address.filter { it in '0'..'9' }.takeLast(SHORTENED_DIGITS)
    } else {
        address.trim().uppercase(Locale.ROOT)
    }

private fun textOf(message: StoredMessage): String =
    if (message.ref.kind == MessageKind.SMS) {
        message.body
    } else {
        message.parts
            .filter { mimeType(it) == TEXT_TYPE }
            .sortedWith(PART_ORDER)
            .joinToString("") { it.text.orEmpty() }
    }

private fun attachments(message: StoredMessage): List<StoredPart> =
    message.parts
        .filterNot { mimeType(it) == TEXT_TYPE || mimeType(it) == LAYOUT_TYPE }
        .sortedWith(compareBy({ it.sha256 }, { it.contentType }, { it.byteLength }))

private fun mimeType(part: StoredPart) =
    part.contentType
        .substringBefore(';')
        .trim()
        .lowercase(Locale.ROOT)

// SHA-256 over fields that each carry their length in front; a missing field has the length -1.
private class Print {
    private val digest = MessageDigest.getInstance("SHA-256")

    fun text(value: String?) {
        length(value?.length ?: -1)
        if (value != null) {
            // The characters as they are: an encoder would turn every broken one into the same byte.
            val bytes = ByteBuffer.allocate(value.length * Char.SIZE_BYTES)
            bytes.asCharBuffer().put(value)
            digest.update(bytes)
        }
    }

    fun number(value: Long?) = text(value?.toString())

    fun <T> list(
        items: List<T>,
        each: Print.(T) -> Unit,
    ) {
        length(items.size)
        items.forEach { each(it) }
    }

    fun done(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())

    private fun length(value: Int) = digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(0, value))
}
