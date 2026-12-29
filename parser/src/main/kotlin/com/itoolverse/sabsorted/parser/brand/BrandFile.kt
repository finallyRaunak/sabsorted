// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.brand

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.text.MessageText

private const val BRANDS = "brands.tsv"
private const val SENDER_CODES = "sender-codes.tsv"
private const val RESOURCES = "/com/itoolverse/sabsorted/parser/"
private const val NOT_FOR_TEXT = "!"
private const val NO_CATEGORY = "-"
private const val SOURCE_START = "https://"

// For a code with no public page, seen by a maintainer in a real message.
private const val SEEN_IN_A_MESSAGE = "received"
private val BRAND_ID = Regex("[a-z0-9_]+")
private val CODE = Regex("[A-Za-z0-9]{3,11}")
private const val FIELDS_WITHOUT_OTHER_NAMES = 2
private const val FIELDS_WITH_OTHER_NAMES = 3
private const val CODE_FIELDS = 4

// A name with an amount or a sentence end in it could never be found in a message.
private fun madeOfWords(name: String): Boolean {
    val words = MessageText.of(name).words
    return words.isNotEmpty() && words.all { it.amount == null && it.sentence == 0 }
}

private fun isSource(source: String): Boolean =
    source == SEEN_IN_A_MESSAGE || (source.startsWith(SOURCE_START) && source.length > SOURCE_START.length)

/**
 * Reads the two brand files: one entry to a line, parts separated by tabs, `#` for comments.
 * A wrong line stops the reading with an [IllegalArgumentException] that gives only its place.
 */
internal object BrandFile {
    fun bundledBrands(): List<Brand> = brands(resource(BRANDS), BRANDS)

    fun bundledCodes(brands: List<Brand>): List<SenderCode> = codes(resource(SENDER_CODES), SENDER_CODES, brands)

    fun brands(
        content: String,
        file: String,
    ): List<Brand> {
        val ids = HashSet<String>()
        return entries(content, file) { fields -> brand(fields)?.takeIf { ids.add(it.id) } }
    }

    fun codes(
        content: String,
        file: String,
        brands: List<Brand>,
    ): List<SenderCode> {
        val ids = brands.mapTo(HashSet()) { it.id }
        val seen = HashSet<String>()
        return entries(content, file) { fields ->
            code(fields)?.takeIf { it.brandId in ids && seen.add(it.code) }
        }
    }

    // [read] gets the parts of one line and returns null for a wrong one.
    private fun <T : Any> entries(
        content: String,
        file: String,
        read: (List<String>) -> T?,
    ): List<T> =
        content
            .removePrefix("\uFEFF")
            .lineSequence()
            .withIndex()
            .filterNot { (_, line) -> line.isBlank() || line.startsWith("#") }
            .map { (index, line) ->
                requireNotNull(read(line.split('\t').map { it.trim() })) { "$file line ${index + 1}" }
            }.toList()

    private fun brand(fields: List<String>): Brand? {
        val others = fields.getOrNull(FIELDS_WITHOUT_OTHER_NAMES).orEmpty()
        val otherNames = if (others.isEmpty()) emptyList() else others.split('|').map { it.trim() }
        val written = listOfNotNull(fields.getOrNull(1)) + otherNames
        val names = written.map { it.removePrefix(NOT_FOR_TEXT) }
        val right =
            fields.size in FIELDS_WITHOUT_OTHER_NAMES..FIELDS_WITH_OTHER_NAMES &&
                BRAND_ID.matches(fields.first()) &&
                names.all(::madeOfWords)
        val notForText = written.filter { it.startsWith(NOT_FOR_TEXT) }.map { it.removePrefix(NOT_FOR_TEXT) }
        return if (right) Brand(fields.first(), names.first(), names.drop(1), notForText.toSet()) else null
    }

    private fun code(fields: List<String>): SenderCode? =
        if (fields.size == CODE_FIELDS) code(fields.iterator()) else null

    private fun code(parts: Iterator<String>): SenderCode? {
        val code = parts.next()
        val brandId = parts.next()
        val category = parts.next()
        val source = parts.next()
        val listed = listedCategory(category)
        val right =
            CODE.matches(code) &&
                (listed != null || category == NO_CATEGORY) &&
                isSource(source)
        return if (right) SenderCode(code, brandId, listed, source) else null
    }

    // A code can only say what a business mostly sends; the other categories come from the message.
    private fun listedCategory(written: String): Category? =
        listOf(Category.MONEY, Category.ORDERS).firstOrNull { it.name == written }

    private fun resource(name: String): String {
        val stream = checkNotNull(BrandFile::class.java.getResourceAsStream(RESOURCES + name)) { "$name is missing" }
        return stream.reader(Charsets.UTF_8).use { it.readText() }
    }
}
