// What the watcher takes for a mark, and which files it lets hold one.

package com.itoolverse.sabsorted.privacy

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchTest {
    @Test
    fun `what a default toString says of an object is no mark`() {
        assertEquals(emptySet<Mark>(), marksIn("SearchPage@673919a7"))
    }

    @Test
    fun `a number joined to a date is found, and a random number is not`() {
        assertEquals(setOf(Mark.NUMBER), marksIn("c${MARK_NUMBER}1800000000000"))
        assertEquals(emptySet<Mark>(), marksIn("sent/9058377390479666279"))
    }

    @Test
    fun `only the files of the records, by their whole names, may hold a mark`() {
        listOf("x/user.db", "x/user.db-wal", "x/user.db.new-journal", "x/derived.db-shm", "x/open_replies.tmp")
            .forEach { assertEquals(it, EVERY_MARK, mayHold(it)) }
        listOf("x/user.db.log", "x/open_replies.bak", "x/reserve2", "x/draft_notes", "x/mms/stray")
            .forEach { assertEquals(it, emptySet<Mark>(), mayHold(it)) }
    }
}
