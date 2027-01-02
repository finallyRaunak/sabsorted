// What a restore takes of a file, where that is less than the file format holds. The writer keeps to these too, so
// that a file that was read back as good is not one that a restore refuses, or drops from without a word.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.MAX_ATTACHMENT_BYTES

/**
 * An SMS body longer than this is not put back. Android takes a new row in one call, and a call holds little more
 * than this, so a longer body cannot be added. The store's read window is about four times as large.
 */
internal const val MOST_BODY_CHARS = 500_000

/** The same for the text of a picture message, which is one row too. */
internal fun isTooLongForARow(text: String?) = text != null && text.length > MOST_BODY_CHARS

/** The texts of one picture message that are kept in chunks, all of them together. A restore holds them at once. */
internal const val MOST_MESSAGE_TEXT_BYTES = MAX_ATTACHMENT_BYTES

/** Rules, list entries or chats of one kind. Far more than a person makes. */
internal const val MOST_CHOICES = 50_000

/** What all of those and the settings take together, in characters. A file with more is refused whole. */
internal const val MOST_CHOICE_CHARS = 8_000_000L
