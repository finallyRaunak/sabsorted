// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

@file:Suppress("MagicNumber") // Made-up dates, and times a second apart.

// Made-up messages for the search, for equal messages and for numbers that end alike, and what is found.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.SearchPosition
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

private const val PROBE_NUMBER = 90_300
private const val TWIN_NUMBER = 90_100
private const val HOME_TWIN = "+915550090101"
private const val AWAY_TWIN = "+445550090101"
private const val SEARCH_PAGE = 500

/** A word that only the message to be removed holds. The script looks for its bytes in the index. */
internal const val REMOVED_WORD = "zqremovedword"

/** [near] must not be found by [query]; [target] must. */
internal class Probe(
    val name: String,
    val query: String,
    val target: String,
    val near: String,
    val targetDate: LocalDate? = null,
    val nearDate: LocalDate? = null,
)

// Every word of a query also finds longer words that start with it, so no near miss does that.
internal val PROBES =
    listOf(
        Probe("vowelMarks", "किताब", "यह एक बनावटी किताब है", "यह एक बनावटी कीताब है"),
        Probe("hindiDigits", "78412", "बनावटी पार्सल ७८४१२ आया", "बनावटी पार्सल ७८४१३ आया"),
        Probe("asciiDigits", "५६०९३", "Made-up parcel 56093 arrived", "Made-up parcel 56094 arrived"),
        Probe("plainAmount", "1240", "Made-up bill of Rs 1240 is due", "Made-up bill of Rs 1241 is due"),
        Probe("commaAmount", "7,310.00", "Made-up Rs 7,310.00 paid", "Made-up Rs 7,311.00 paid"),
        Probe(
            "month",
            "march",
            "Made-up gardening note zqmonth",
            "Made-up market note zqmonth",
            LocalDate.of(2019, 3, 14),
            LocalDate.of(2019, 4, 14),
        ),
        Probe(
            "monthAndYear",
            "march 2018",
            "Made-up cycling note",
            "Made-up cycling note",
            LocalDate.of(2018, 3, 14),
            LocalDate.of(2017, 3, 14),
        ),
        Probe("removed", REMOVED_WORD, "Made-up note $REMOVED_WORD", "Made-up note kept"),
    )

private fun probeFile(context: Context) = File(dataDirectory(context), "probes.txt")

internal fun addProbes(context: Context): Map<String, Any> {
    val writer = DataWriter(context)
    val now = System.currentTimeMillis()
    val lines = mutableListOf<String>()
    PROBES.forEachIndexed { index, probe ->
        listOf("target" to (probe.target to probe.targetDate), "near" to (probe.near to probe.nearDate))
            .forEachIndexed { at, (role, message) ->
                val (text, date) = message
                val dateMs =
                    date?.atStartOfDay(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
                        ?: (now - index * 2_000L - at * 1_000L)
                val filled = Filled(phoneSender(PROBE_NUMBER), text, dateMs, incoming = true, isPicture = false)
                lines += "${probe.name} $role ${writer.one(filled).ref}"
            }
    }
    probeFile(context).writeText(lines.joinToString("\n"))
    return mapOf("added" to lines.size)
}

/** Removes the message that alone holds [REMOVED_WORD]. */
internal fun removeProbe(context: Context): Map<String, Any> {
    val ref = probeFile(context).readLines().first { it.startsWith("removed target ") }.substringAfterLast(' ')
    return mapOf("removed" to DataWriter(context).remove(ref))
}

/** For each probe: whether the target and the near miss were among all that the query found. */
internal suspend fun findProbes(
    context: Context,
    data: DataEntryPoint,
): Map<String, Any> {
    val refs = probeFile(context).readLines().map { it.split(' ') }.associate { (it[0] to it[1]) to it[2] }
    return PROBES.associate { probe ->
        val found = HashSet<String>()
        var after: SearchPosition? = null
        var isComplete = true
        do {
            val page = data.search().search(probe.query, SearchFilter(), after, SEARCH_PAGE)
            page.messages.forEach {
                found += it.handle.ref.kind.name
                    .first()
                    .lowercase() + it.handle.ref.id
            }
            isComplete = isComplete && page.complete
            after = page.next
        } while (after != null && isComplete)
        probe.name to
            mapOf(
                "target" to (refs[probe.name to "target"] in found),
                "near" to (refs[probe.name to "near"] in found),
                "complete" to isComplete,
            )
    }
}

/** Two equal messages of one millisecond, and two numbers of different countries with the same last 10 digits. */
internal fun addTwins(context: Context): Map<String, Any> {
    val writer = DataWriter(context)
    val now = System.currentTimeMillis()

    fun add(
        sender: String,
        text: String,
        dateMs: Long,
    ) = writer.one(Filled(sender, text, dateMs, incoming = true, isPicture = false)).ref
    val twin = phoneSender(TWIN_NUMBER)
    return mapOf(
        "twins" to listOf(add(twin, "Made-up equal message", now), add(twin, "Made-up equal message", now)),
        "home" to add(HOME_TWIN, "Made-up message from one country", now - 1_000),
        "away" to add(AWAY_TWIN, "Made-up message from another country", now - 2_000),
    )
}
