// The order of the parts of a picture message in an XML file, and so of a message read from one. Android reads
// parts by their number. The export, the import and the pairing of a restore with an XML file all go by this.

package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.data.identity.LAYOUT_TYPE

/** The number the export writes for a part: -1 for the layout, as Android numbers it, else its place. */
internal fun xmlNumberOf(
    type: String,
    index: Int,
): Long = if (type == LAYOUT_TYPE) -1L else index.toLong()

/** [parts] by their [number] in a file. Those of one number stay as they stand. */
internal fun <T> inXmlOrder(
    parts: List<T>,
    number: (T) -> Long,
): List<T> = parts.sortedBy(number)
