// The person at the made-up phone, who swipes and taps alerts away, and the word of it that reaches the poster.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.HEADER_PREFIX
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import kotlin.random.Random

/** Within this the word of a swipe or a tap arrives: less than the poster waits before it posts again. */
internal const val INTENT_MS = 400L
private const val LATE_MS = 3_000L

class MadeUpPerson(
    private val random: Random,
    private val phone: MeddledPhone,
    private val poster: () -> CheckedPoster,
) {
    private val android = phone.android
    private val book = phone.book

    /** Swipes and taps whose word is still on its way: when, and what. */
    private val intents = mutableListOf<Word>()
    val isHeardFromStill get() = intents.isNotEmpty()

    fun isStillHeardFrom(tag: String) = intents.any { it.tag == tag }

    /** [stamp]: what the intent of the alert the person saw carries. */
    private class Word(
        val at: Long,
        val tag: String,
        val stamp: Long,
    )

    private fun listedTags() = android.list().mapNotNull { it.tag }.filter { !it.startsWith(HEADER_PREFIX) }

    /**
     * A swipe, or a tap on the alert itself. Android takes it off the screen at once; its word comes a little
     * later.
     */
    fun takeAway(how: String) {
        book.observe()
        val tag = listedTags().randomOrNull(random) ?: return
        note(how, tag)
        android.dismiss(tag)
    }

    // A chat's whole group swiped away: Android takes the header and every child along, listed or not, and
    // sends the word of each.
    fun swipeGroup() {
        book.observe()
        val header =
            android.list().filter { it.tag?.startsWith(HEADER_PREFIX) == true }.randomOrNull(random)
                ?: return takeAway("swipe")
        val group = header.group ?: return
        android.members(group).forEach { note("group swipe", it) }
        android.dismissGroup(group)
    }

    // What the person has done with [tag], while Android still holds it.
    private fun note(
        how: String,
        tag: String,
    ) {
        val stood = if (tag == SUMMARY_TAG) book.stoodFor() else setOf(tag)
        book.dismissed.addAll(stood)
        book.foundSinceSwiped.removeAll(stood)
        book.gone.addAll(stood)
        book.messages[tag]?.let { alert ->
            // Gone before any look could see it, so the poster may take it for lost and post it once more.
            // From half a second after its post, one that no look has had cannot be told from a lost one.
            if (tag !in phone.looked) {
                book.allowedSounds.merge(tag, 1, Int::plus)
            } else if (phone.marks.holds(alert.key) && (android.posting(tag)?.heard ?: 0) >= book.heardStamp(tag)) {
                book.closed.add(tag)
            }
        }
        book.log("$how $tag $stood")
        // Now and then the word is very late.
        val delay = if (random.nextInt(8) == 0) random.nextLong(INTENT_MS, LATE_MS) else random.nextLong(0, INTENT_MS)
        val stamp = android.posting(tag)?.heard ?: 0
        if (tag == SUMMARY_TAG) book.summaryGone(tag)
        intents.add(Word(phone.clock.now() + delay, tag, stamp))
    }

    /** Hands the poster every word that is due. */
    fun deliver() {
        while (true) {
            val due = intents.firstOrNull { it.at <= phone.clock.now() } ?: return
            intents.remove(due)
            tell(due)
        }
    }

    private fun tell(word: Word) {
        // Law 10: a word about an older alert of the tag than the one handed to Android since changes nothing.
        val isOld = word.stamp < book.heardStamp(word.tag)
        // A summary posted since may have told more; this word settles that too, unless that one has rung.
        if (word.tag == SUMMARY_TAG) {
            val told = if (isOld) book.toldBy(word.stamp) else book.inListedSummary
            book.dismissed.addAll(told)
            book.gone.addAll(told)
        }
        val isThere = android.holds(word.tag)
        book.log("word of ${word.tag} old=$isOld")
        if (!isOld) book.takeDown(word.tag)
        poster().dismissed(word.tag, word.stamp)
        if (isOld && isThere && !android.holds(word.tag)) book.cancelledByAnOldWord(word.tag)
    }
}
