package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MARK_MS = 2_000L
private const val WIDE = 60
private const val LIMIT = 25
private const val TEN = 10

/** What is urgent goes first, and within which time a code is listed when every note takes two seconds. */
class PosterUrgentTest {
    /** Each note as it began: what for, and whether the codes watched were all listed. */
    private class Slow(
        val rig: AlertRig,
    ) {
        val notes = mutableListOf<Pair<Boolean, Boolean>>()
        var watched = emptyList<NewAlert>()
        var during: () -> Unit = {}
        var start = 0L

        init {
            rig.marks.onSet = { _, seen ->
                if (watched.isNotEmpty()) notes.add(seen to watched.all { rig.android.holds(it.key.tag) })
                during()
                rig.clock.advance(MARK_MS)
            }
        }

        fun post(codes: List<NewAlert>) {
            watched = codes
            start = rig.clock.now()
            rig.queue(codes)
        }

        /** From the post until the last of the codes was listed. */
        fun took(): Long =
            watched.maxOf { code ->
                val listedFor = rig.android.listedFor(code.key.tag)
                assertTrue("${code.key.tag} is not listed", listedFor != null)
                rig.clock.now() - listedFor!! - start
            }

        /** Notes written while a code was missing. */
        fun notesBefore() = notes.filter { !it.second }.map { it.first }
    }

    private fun codes(count: Int) = (1L..count).map { code(100 + it, received = 100 + it) }

    private fun loseOnce(code: NewAlert) {
        var isLost = false
        slow.rig.android.drops = { tag -> tag == code.key.tag && !isLost.also { isLost = true } }
    }

    private var slow = Slow(AlertRig(WIDE))

    @Test
    fun aLostCodeIsListedWithinASecondWhateverNotesAreOwed() {
        for (owed in listOf(0, TEN, 40)) {
            slow = Slow(AlertRig(WIDE))
            val code = codes(1)
            loseOnce(code[0])
            slow.rig.queue(slow.rig.ordinary(1L..owed))
            slow.post(code)

            slow.rig.executor.runAll()

            assertTrue("$owed owed: ${slow.took()} ms", slow.took() <= 1_000)
            assertEquals("$owed owed: notes of others first", emptyList<Boolean>(), slow.notesBefore())
        }
    }

    @Test
    fun aNoteUnderWayDelaysALostCodeByItsOwnTimeOnly() {
        for (owed in listOf(1, TEN, 40)) {
            slow = Slow(AlertRig(WIDE))
            val code = codes(1)
            loseOnce(code[0])
            slow.rig.queue(slow.rig.ordinary(1L..owed))
            var isPosted = false
            slow.during = {
                if (!isPosted) {
                    isPosted = true
                    slow.post(code)
                    slow.notes.add(true to true)
                }
            }

            slow.rig.executor.runAll()

            assertTrue("$owed owed: ${slow.took()} ms", slow.took() <= 3_000)
        }
    }

    /** A tray the poster has filled as far as it fills it. */
    private fun full(): Slow {
        val rig = AlertRig(LIMIT)
        rig.post(*rig.ordinary(1L..30).toTypedArray())
        return Slow(rig)
    }

    @Test
    fun oneNewCodeIntoAFullTrayIsListedAtOnce() {
        slow = full()

        slow.post(codes(1))
        slow.rig.executor.runAll()

        assertEquals(0, slow.took())
    }

    @Test
    fun tenNewCodesIntoAFullTrayAreListedWithinTenSeconds() {
        slow = full()

        slow.post(codes(TEN))
        slow.rig.executor.runAll()

        assertTrue("${slow.took()} ms", slow.took() <= 10_000)
        assertEquals("notes of others first", emptyList<Boolean>(), slow.notesBefore().filter { it })
    }

    /** The phone keeps no more than it holds now, which is fewer than its number says. */
    private fun fullUnknown(): Slow = full().also { it.rig.android.limit = it.rig.android.size }

    @Test
    fun oneNewCodeIntoATrayNotKnownToBeFullIsListedAfterTwoNotesAtMost() {
        slow = fullUnknown()

        slow.post(codes(1))
        slow.rig.executor.runAll()

        assertTrue("${slow.took()} ms", slow.took() <= 2 * MARK_MS + 1_500)
        assertTrue("notes ${slow.notesBefore()}", slow.notesBefore().size <= 2)
    }

    @Test
    fun tenNewCodesIntoATrayNotKnownToBeFullTakeOneNoteEach() {
        slow = fullUnknown()

        slow.post(codes(TEN))
        slow.rig.executor.runAll()

        assertTrue("${slow.took()} ms", slow.took() <= TEN * MARK_MS + 3_000)
        assertTrue("notes ${slow.notesBefore()}", slow.notesBefore().size <= TEN)
    }

    @Test
    fun aMissingOrdinaryAlertHoldsUpNoNoteOfAnother() {
        slow = Slow(AlertRig(WIDE))
        val lost = alert(50, received = 50)
        loseOnce(lost)
        slow.rig.queue(slow.rig.ordinary(1L..3))
        slow.post(listOf(lost))

        slow.rig.executor.runAll()

        assertTrue(slow.notesBefore().isNotEmpty())
    }

    @Test
    fun aCodeAfterTheSummaryWasGivenUpStillGetsAPlace() {
        val rig = AlertRig(TEN)
        rig.android.drops = { it == SUMMARY_TAG }
        rig.post(*rig.ordinary(1L..rig.room.toLong()).toTypedArray())
        // Given up by now; more come than the places kept free take.
        val codes = codes(rig.spare + 3)
        rig.queue(codes)

        rig.executor.runAll()

        assertTrue(codes.filterNot(rig::isShown).toString(), codes.all(rig::isShown))
        assertTrue(rig.ordinary(1L..rig.room.toLong()).all(rig::isSeen))
    }
}
