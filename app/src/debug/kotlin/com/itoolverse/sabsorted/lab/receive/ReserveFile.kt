// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

private const val RESERVE_BYTES = 256 * 1024
private const val PLACE = 4096
private const val MAGIC = 0x53414252
private const val MAGIC_BYTES = Int.SIZE_BYTES

// A delivery may write while recovery frees: without this, the zeros could land on the new entry.
private val writing = Any()

/**
 * A file made in advance, so that keeping a message in it needs no new space. It is cut into
 * places of 4 KB; a message takes as many in a row as it needs and is recognised only when its
 * length and checksum agree.
 */
@Suppress("TooManyFunctions")
class ReserveFile(
    private val file: File,
    private val size: Int = RESERVE_BYTES,
) : HoldPlace {
    /** Writes real zeros up to the full size. Never shortens or clears what is there. */
    fun prepare() {
        synchronized(writing) { prepareLocked() }
    }

    private fun prepareLocked() {
        val missing = size - file.length()
        if (missing <= 0) return
        file.parentFile?.mkdirs()
        FileOutputStream(file, true).use {
            it.write(ByteArray(missing.toInt()))
            it.fd.sync()
        }
    }

    /** False when not prepared, full, or the message did not read back. */
    fun put(sms: IncomingSms): Boolean =
        synchronized(writing) {
            runCatching {
                val record = HeldRecord.encode(sms)
                val bytes =
                    ByteBuffer
                        .allocate(MAGIC_BYTES + record.size)
                        .putInt(MAGIC)
                        .put(record)
                        .array()
                val start = freeRun(places(bytes.size)) ?: return false
                write(start, bytes)
                entries().any { it.first == start && it.second.sms.body == sms.body }
            }.getOrDefault(false)
        }

    override fun complete(): List<HeldSms> =
        synchronized(writing) { entries().map { it.second }.sortedBy { it.sms.arrivedAt } }

    override fun markTried(h: HeldSms) = mark(h, tried = true, alerted = false)

    override fun markAlerted(h: HeldSms) = mark(h, tried = false, alerted = true)

    override fun markUnalerted(h: HeldSms) {
        synchronized(writing) { if (holds(h)) HeldRecord.unalert(file, flagsAt(h)) }
    }

    private fun holds(h: HeldSms) =
        entries().any { "${it.first}" == h.ref && it.second.sms.arrivedAt == h.sms.arrivedAt }

    // A mark may come after its place was freed and taken again: it is for that message alone.
    private fun mark(
        h: HeldSms,
        tried: Boolean,
        alerted: Boolean,
    ) {
        synchronized(writing) { if (holds(h)) HeldRecord.mark(file, flagsAt(h), tried, alerted) }
    }

    fun free(h: HeldSms) {
        synchronized(writing) { freeLocked(h) }
    }

    private fun freeLocked(h: HeldSms) {
        val start = h.ref.toInt()
        val length = entryBytes(file.readBytes(), start * PLACE) ?: return
        // The start goes first: once it is gone, the rest is never read.
        write(start, ByteArray(MAGIC_BYTES))
        write(start, ByteArray(places(length) * PLACE))
    }

    override fun remove(h: HeldSms) = free(h)

    private fun flagsAt(h: HeldSms) = h.ref.toLong() * PLACE + MAGIC_BYTES

    private fun places(bytes: Int) = (bytes + PLACE - 1) / PLACE

    private fun write(
        place: Int,
        bytes: ByteArray,
    ) {
        RandomAccessFile(file, "rw").use {
            it.seek(place.toLong() * PLACE)
            it.write(bytes)
            it.fd.sync()
        }
    }

    /** The bytes an entry at [offset] takes, or null when there is no whole one. */
    @Suppress("ReturnCount")
    private fun entryBytes(
        all: ByteArray,
        offset: Int,
    ): Int? {
        if (all.size - offset < MAGIC_BYTES + RECORD_HEADER) return null
        val buffer = ByteBuffer.wrap(all)
        if (buffer.getInt(offset) != MAGIC) return null
        HeldRecord.decode(all, offset + MAGIC_BYTES, "") ?: return null
        return MAGIC_BYTES + RECORD_HEADER + buffer.getInt(offset + MAGIC_BYTES + 1)
    }

    /** Each whole entry with the place it starts at. */
    private fun entries(): List<Pair<Int, HeldSms>> {
        if (!file.exists()) return emptyList()
        val all = file.readBytes()
        val found = mutableListOf<Pair<Int, HeldSms>>()
        var place = 0
        while (place * PLACE < all.size) {
            val length = entryBytes(all, place * PLACE)
            if (length == null) {
                place++
            } else {
                found += place to checkNotNull(HeldRecord.decode(all, place * PLACE + MAGIC_BYTES, "$place"))
                place += places(length)
            }
        }
        return found
    }

    /** The first of [needed] free places in a row. */
    private fun freeRun(needed: Int): Int? {
        val all = file.readBytes()
        val taken = entries().flatMap { (start, _) -> start until start + places(entryBytes(all, start * PLACE)!!) }
        return (0..(file.length() / PLACE).toInt() - needed).firstOrNull { start ->
            taken.none {
                it in
                    start until start + needed
            }
        }
    }
}
