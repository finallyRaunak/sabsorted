package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.messaging.mms.inFront

/**
 * What Android names the files of the parts of one message after, by their index. It refuses a part whose name is
 * too long for a file, and two of one name written within one millisecond would want one file. So names are cut,
 * and those that are equal or missing get their index in front; where that still leaves two equal, all do. The name
 * itself is kept whole beside it.
 */
internal fun locationsOf(parts: List<FilePart>): Map<Int, String> {
    val names = parts.associate { it.index to fileName(it.name) }
    val times = names.values.groupingBy { it }.eachCount()
    val some =
        names.mapValues { (index, name) ->
            if (name == null || times.getValue(name) > 1) numbered(index, name) else name
        }
    if (some.values.toSet().size == some.size) return some
    return names.mapValues { (index, name) -> numbered(index, name) }
}

private fun numbered(
    index: Int,
    name: String?,
) = inFront("$index-", name ?: "part")

private fun fileName(name: String?): String? =
    name
        ?.substringAfterLast('/')
        ?.filterNot { it.isISOControl() }
        ?.ifBlank { null }
        ?.let { inFront("", it) }
