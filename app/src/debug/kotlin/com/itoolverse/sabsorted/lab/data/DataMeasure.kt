// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Times, the plan of the word query, a held lock, the way in while it is held, and memory.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import androidx.room3.useReaderConnection
import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant
import java.time.ZoneId

private const val FIRST_PAGE = 30
private const val SEARCH_PAGE = 50
private const val SAMPLE_MS = 2_000L
private const val WAY_IN_NUMBER = 90_200
private const val HELD = "held"
private const val SECOND_MS = 1_000L

private val QUERIES =
    listOf(
        "otp",
        "bill",
        "due",
        "credited",
        "debited",
        "1240",
        "1,240.00",
        "march",
        "march 2019",
        "order",
        "delivered",
        "account",
        "offer",
        "balance",
        "रुपये",
        "किताब",
        "payment",
        "card",
        "recharge",
        "train",
    )

private suspend fun <T> timed(
    into: MutableList<Long>,
    work: suspend () -> T,
): T {
    val from = SystemClock.elapsedRealtime()
    return work().also { into += SystemClock.elapsedRealtime() - from }
}

/** Milliseconds of the first page and of all pages of each list, of each tab of the inbox, and of 20 searches. */
internal suspend fun timeLists(data: DataEntryPoint): Map<String, Any> {
    val answer = LinkedHashMap<String, Any>()
    MessagePlace.entries.forEach { place ->
        val times = mutableListOf<Long>()
        timed(times) { data.messages().chats(place).next(FIRST_PAGE) }
        val all = timed(times) { everything(data.messages().chats(place)) }
        answer["${place.name}firstMs"] = times[0]
        answer["${place.name}allMs"] = times[1]
        answer["${place.name}chats"] = all.size
    }
    Category.entries.forEach { category ->
        val times = mutableListOf<Long>()
        timed(times) { data.messages().chats(MessagePlace.INBOX, category).next(FIRST_PAGE) }
        answer["tab${category.name}firstMs"] = times[0]
    }
    val starred = mutableListOf<Long>()
    timed(starred) { everything(data.messages().starred()) }
    answer["starredAllMs"] = starred[0]
    val searches = mutableListOf<Long>()
    QUERIES.forEach { query -> timed(searches) { data.search().search(query, SearchFilter(), null, SEARCH_PAGE) } }
    answer["searchMs"] = searches
    answer["plan"] = wordQueryPlan(data)
    return answer
}

// A copy of the word query of `SearchDao.hits`, which builds its own text: keep the two alike.
private suspend fun wordQueryPlan(data: DataEntryPoint): List<String> =
    checkNotNull(
        data.databases().derived { derived ->
            derived.useReaderConnection { connection ->
                connection.usePrepared(
                    "EXPLAIN QUERY PLAN SELECT m.* FROM message m INDEXED BY index_message_list_date_ms " +
                        "WHERE m.placement != 'BIN' AND (m.list_date_ms, m.row_id) < (1, 1) AND m.row_id IN " +
                        "(SELECT rowid FROM search_index WHERE search_index MATCH 'made*') " +
                        "ORDER BY m.list_date_ms DESC, m.row_id DESC LIMIT 50",
                ) { statement ->
                    buildList { while (statement.step()) add(statement.getText(statement.getColumnCount() - 1)) }
                }
            }
        },
    )

private suspend fun isImportFinished(data: DataEntryPoint) =
    data.databases().derived { it.dao().state(SyncKey.IMPORT_FINISHED) != null } == true

/** Holds the writer lock and a write transaction on both databases; the file `held` is there meanwhile. */
internal suspend fun hold(
    context: Context,
    data: DataEntryPoint,
    seconds: Int,
): Map<String, Any> {
    val flag = File(dataDirectory(context), HELD)
    var held = false
    var importFinished = true
    data.lock().withLock {
        importFinished = isImportFinished(data)
        data.databases().user { user ->
            data.databases().derived { derived ->
                user.withWriteTransaction {
                    derived.withWriteTransaction {
                        flag.createNewFile()
                        held = true
                        try {
                            delay(seconds * SECOND_MS)
                        } finally {
                            flag.delete()
                        }
                    }
                }
            }
        }
    }
    return mapOf("held" to held, "seconds" to seconds, "importFinished" to importFinished)
}

/** Saves [count] received messages while the hold lasts, with the parser's quick check on each. */
internal suspend fun wayIn(
    context: Context,
    data: DataEntryPoint,
    count: Int,
): Map<String, Any> {
    val flag = File(dataDirectory(context), HELD)
    val times = mutableListOf<Long>()
    val ids = mutableListOf<Long>()
    var duringHold = 0
    val importFinished = isImportFinished(data)
    repeat(count) { index ->
        val source = PracticeSet.all[index % PracticeSet.all.size].sms
        val now = System.currentTimeMillis()
        val wasHeld = flag.exists()
        timed(times) {
            ids += data.store().insertIncoming(NewSms(phoneSender(WAY_IN_NUMBER), source.body, now + index, null, null))
            MessageSorter().quickCheck(
                phoneSender(WAY_IN_NUMBER),
                source.body,
                Instant.ofEpochMilli(now),
                ZoneId.systemDefault(),
            )
        }
        if (wasHeld && flag.exists()) duringHold++
    }
    // Read while the databases may still be held, as a screen would: the first page of the inbox, then the chat.
    val pageTime = mutableListOf<Long>()
    val chatTime = mutableListOf<Long>()
    val chats =
        timed(pageTime) {
            data
                .messages()
                .chats(MessagePlace.INBOX)
                .next(FIRST_PAGE)
                .map { it.chatKey }
                .filter { it.endsWith(phoneSender(WAY_IN_NUMBER)) }
        }
    val listed =
        timed(chatTime) {
            chats
                .flatMap { data.messages().chat(it).next(SEARCH_PAGE) }
                .mapTo(HashSet()) { it.handle.ref.id }
        }
    val heldWhenListed = flag.exists()
    File(dataDirectory(context), "filled.txt").appendText(ids.filter { it > 0 }.joinToString("") { "s$it\n" })
    return mapOf(
        "asked" to count,
        "importFinished" to importFinished,
        "saved" to ids.count { it > 0 },
        "slowestMs" to (times.maxOrNull() ?: -1),
        "duringHold" to duringHold,
        "heldWhenListed" to heldWhenListed,
        "firstPageMs" to pageTime[0],
        "chatMs" to chatTime[0],
        "listed" to ids.count { it in listed },
        "ids" to ids.filter { it > 0 }.map { "s$it" },
    )
}

/** A sample of the process's memory every 2 seconds, in KB, until the time is up or `stop` is there. */
internal suspend fun sampleMemory(
    context: Context,
    seconds: Int,
): Map<String, Any> {
    val folder = dataDirectory(context)
    val stop = File(folder, "stop").apply { delete() }
    val samples = mutableListOf<Int>()
    val end = SystemClock.elapsedRealtime() + seconds * SECOND_MS
    while (SystemClock.elapsedRealtime() < end && !stop.exists()) {
        samples += Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
        // Kept on disk as it grows, so that a killed process leaves its samples.
        writeAtOnce(File(folder, "samples.json"), json(mapOf("kb" to samples)))
        delay(SAMPLE_MS)
    }
    return mapOf("kb" to samples)
}
