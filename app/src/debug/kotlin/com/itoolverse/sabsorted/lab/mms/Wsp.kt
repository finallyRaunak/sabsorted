// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The value encodings of WAP-230-WSP, section 8.4, which OMA-TS-MMS_ENC builds on. Written from
// those documents; the content type numbers are the ones Android's PduContentTypes lists.

package com.itoolverse.sabsorted.lab.mms

import java.io.ByteArrayOutputStream

/** The bytes cannot be read. It carries nothing, so that nothing of them can reach a log. */
internal class Unreadable : RuntimeException()

/** The longest octet that is the start of a value with that many octets after it. */
private const val SHORT_LENGTH_MAX = 30
private const val LENGTH_QUOTE = 31
private const val TEXT_START = 32
private const val HIGH_BIT = 0x80
private const val LOW_BITS = 0x7F
private const val QUOTE = 0x7F
private const val UINTVAR_OCTETS = 5
private const val LONG_OCTETS = 8
private const val OCTET = 0xFF
private const val BITS_PER_OCTET = 8
private const val BITS_PER_UINTVAR = 7

internal fun unreadable(): Nothing = throw Unreadable()

/**
 * A place in [data], which it never reads past [end]. Every length is checked against what is
 * left before anything is made from it.
 */
@Suppress("TooManyFunctions")
internal class WspInput(
    private val data: ByteArray,
    private var at: Int = 0,
    private val end: Int = data.size,
) {
    val done get() = at >= end
    val left get() = end - at

    fun peek(): Int = if (done) unreadable() else data[at].toInt() and OCTET

    fun octet(): Int = peek().also { at++ }

    fun take(count: Long): ByteArray {
        val from = skip(count)
        return data.copyOfRange(from, at)
    }

    /** The next [count] octets on their own, so that nothing read from them can pass their end. */
    fun slice(count: Long): WspInput {
        val from = skip(count)
        return WspInput(data, from, at)
    }

    fun rest(): WspInput = slice(left.toLong())

    private fun skip(count: Long): Int {
        if (count < 0 || count > left) unreadable()
        return at.also { at += count.toInt() }
    }

    fun uintvar(): Long {
        var value = 0L
        repeat(UINTVAR_OCTETS) {
            val octet = octet()
            value = (value shl BITS_PER_UINTVAR) or (octet and LOW_BITS).toLong()
            if (octet < HIGH_BIT) return value
        }
        unreadable()
    }

    fun valueLength(): Long {
        val first = octet()
        return when {
            first <= SHORT_LENGTH_MAX -> first.toLong()
            first == LENGTH_QUOTE -> uintvar()
            else -> unreadable()
        }
    }

    fun longInteger(): Long {
        val count = octet()
        if (count !in 1..LONG_OCTETS) unreadable()
        return take(count.toLong()).fold(0L) { value, octet ->
            (value shl BITS_PER_OCTET) or
                (octet.toLong() and OCTET.toLong())
        }
    }

    /** A short integer, one octet with its top bit set, or a long one. */
    fun integer(): Long = if (peek() >= HIGH_BIT) (octet() and LOW_BITS).toLong() else longInteger()

    /** The octets of a text, without the NUL that must end it. */
    fun text(): ByteArray {
        if (peek() == QUOTE) octet()
        var stop = at
        while (stop < end && data[stop] != 0.toByte()) stop++
        if (stop >= end) unreadable()
        return data.copyOfRange(at, stop).also { at = stop + 1 }
    }

    /**
     * Passes over one header value of any kind: its first octet says how long it is. This is what
     * makes a header nobody here knows safe to skip.
     */
    fun skipValue() {
        val first = peek()
        when {
            first <= LENGTH_QUOTE -> {
                val count = valueLength()
                take(count)
            }

            first < HIGH_BIT -> {
                text()
            }

            else -> {
                octet()
            }
        }
    }

    /**
     * The next value on its own, cut by its framing alone, so that what follows is read from the
     * right place whether or not the value itself can be decoded.
     */
    fun value(): WspInput {
        val from = at
        skipValue()
        return WspInput(data, from, at)
    }

    /**
     * The same for a value known to be a string: a length first, or else a text up to its NUL,
     * whatever it starts with. Some senders start one above ASCII with no quote, which
     * [skipValue] would take for a value of one octet.
     */
    fun stringValue(): WspInput {
        val from = at
        if (peek() <= LENGTH_QUOTE) skipValue() else text()
        return WspInput(data, from, at)
    }

    /** A text that nothing but the end of this input need close. */
    fun textToEnd(): ByteArray {
        if (!done && peek() == QUOTE) octet()
        val all = take(left.toLong())
        val stop = all.indexOf(0)
        return if (stop < 0) all else all.copyOf(stop)
    }

    /**
     * The name of the next header as a number with its top bit set, or null for a header named in
     * text, which is passed over. A shift to another table of names cannot be followed safely.
     */
    fun header(): Int? {
        val first = peek()
        if (first >= HIGH_BIT) return octet()
        if (first < TEXT_START || first == QUOTE) unreadable()
        text()
        skipValue()
        return null
    }
}

internal class WspOutput {
    private val bytes = ByteArrayOutputStream()

    fun octets(vararg values: Int) = values.forEach { bytes.write(it) }

    fun raw(value: ByteArray) = bytes.write(value, 0, value.size)

    fun text(value: String) {
        val data = value.toByteArray()
        if (data.isNotEmpty() && data[0] < 0) octets(QUOTE)
        raw(data)
        octets(0)
    }

    fun uintvar(value: Int) {
        var shift = BITS_PER_UINTVAR * (UINTVAR_OCTETS - 1)
        while (shift > 0 && value ushr shift == 0) shift -= BITS_PER_UINTVAR
        while (shift > 0) {
            octets(HIGH_BIT or (value ushr shift and LOW_BITS))
            shift -= BITS_PER_UINTVAR
        }
        octets(value and LOW_BITS)
    }

    fun valueLength(length: Int) {
        if (length <= SHORT_LENGTH_MAX) {
            octets(length)
        } else {
            octets(LENGTH_QUOTE)
            uintvar(length)
        }
    }

    fun toByteArray(): ByteArray = bytes.toByteArray()
}
