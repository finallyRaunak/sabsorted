// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.brand

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.sender.SenderName
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import java.io.IOException

// A name with fewer letters than this is also a common run of letters, unless written in capitals.
private const val ANY_CASE_LETTERS = 4

class Brand(
    val id: String,
    val name: String,
    val otherNames: List<String>,
    /** Names that are also ordinary words or everyday talk, never looked for in a message. */
    val namesNotForText: Set<String> = emptySet(),
)

/** [source] is the public page that states the code. */
class SenderCode(
    val code: String,
    val brandId: String,
    val category: Category?,
    val source: String,
)

internal class BrandMatch(
    val brand: Brand,
    val category: Category?,
)

/** The brands and sender codes the sorter knows (RULE-14). */
class BrandDirectory(
    brands: List<Brand>,
    codes: List<SenderCode>,
) {
    private val brandsById = brands.associateBy { it.id }
    private val codesByCode = codes.associateBy { it.code }
    private val longNames: Phrases
    private val shortNames: Phrases

    init {
        val names =
            brands.flatMap { brand ->
                (listOf(brand.name) + brand.otherNames).filterNot { it in brand.namesNotForText }
            }
        val (long, short) = names.partition { it.count(Char::isLetterOrDigit) >= ANY_CASE_LETTERS }
        longNames = phrases(long)
        shortNames = phrases(short)
    }

    /** Only the exact code of a business header, letter case included. */
    internal fun match(sender: SenderName): BrandMatch? {
        val listed = sender.code?.takeIf { sender.kind == SenderKind.BUSINESS_HEADER }?.let(codesByCode::get)
        val brand = listed?.let { brandsById[it.brandId] } ?: return null
        // A government ending says who sent it, so the brand's usual category does not apply.
        return BrandMatch(brand, listed.category.takeUnless { sender.type == MessageType.GOVERNMENT })
    }

    /** Whether the text holds a listed name as whole words. */
    internal fun namedIn(text: MessageText): Boolean =
        longNames.isIn(text) ||
            shortNames.all(text).any { match ->
                (match.first..match.last).all { text.words[it].cased.none(Char::isLowerCase) }
            }

    // Cut into words the way a message is, so that marks inside a name do not matter.
    @Suppress("SpreadOperator") // Phrases takes its words this way; built once for each directory.
    private fun phrases(names: List<String>): Phrases {
        val entries = names.map { name -> MessageText.of(name).words.joinToString(" ") { it.text } }
        return Phrases(*entries.toTypedArray())
    }

    companion object {
        /** The listed brands, or [empty] when a file cannot be read: sorting goes on without them. */
        val bundled: BrandDirectory by lazy {
            orEmpty {
                val brands = BrandFile.bundledBrands()
                BrandDirectory(brands, BrandFile.bundledCodes(brands))
            }
        }

        val empty: BrandDirectory = BrandDirectory(emptyList(), emptyList())

        // The exceptions a wrong or missing file gives; the build's tests read the files without this.
        internal fun orEmpty(read: () -> BrandDirectory): BrandDirectory =
            try {
                read()
            } catch (ignored: IllegalArgumentException) {
                empty
            } catch (ignored: IllegalStateException) {
                empty
            } catch (ignored: IOException) {
                empty
            }
    }
}
