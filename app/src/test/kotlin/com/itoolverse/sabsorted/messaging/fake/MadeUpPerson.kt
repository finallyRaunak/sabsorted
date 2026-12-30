// The person at the made-up phone, who swipes and taps alerts away, and the word of it that reaches the poster.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.HEADER_PREFIX
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import kotlin.random.Random

/** Within this the word of a swipe or a tap arrives: less than the poster waits before it posts again. */
internal const val INTENT_MS = 400L

/** While it waits for a post to be listed, the poster looks at least this often. */
private const val LOOK_MS = 500L

class MadeUpPerson(
    private val random: Random,
    private val phone: MeddledPhone,
    private val poster: () -> CheckedPoster,
) {
    private val android = phone.android
    private val book = phone.book

    /** Swipes and taps whose word is still on its way: when, and what. */
    private val intents = mutableListOf<Pair<Long, String>>()
    val isHeardFromStill get() = intents.isNotEmpty()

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
        book.gone.addAll(stood)
        book.messages[tag]?.let { alert ->
            // Gone before any look could see it, so the poster may take it for lost and post it once more.
            // A hung worker has not looked, however long it has been listed.
            val isJustListed = phone.hasNotLookedSinceHang(LOOK_MS) || (android.listedFor(tag) ?: 0) < LOOK_MS
            if (tag !in phone.looked && isJustListed) {
                book.allowedSounds.merge(tag, 1, Int::plus)
            } else if (phone.marks.isSeen(alert.key)) {
                book.closed.add(tag)
            }
        }
        book.log("$how $tag $stood")
        intents.add(phone.clock.now() + random.nextLong(0, INTENT_MS) to tag)
    }

    /** Hands the poster every word that is due. */
    fun deliver() {
        while (true) {
            val due = intents.firstOrNull { it.first <= phone.clock.now() } ?: return
            intents.remove(due)
            // A summary posted since may have told more; this word settles that too.
            if (due.second == SUMMARY_TAG) {
                book.dismissed.addAll(book.inListedSummary)
                book.gone.addAll(book.inListedSummary)
            }
            book.log("word of ${due.second}")
            book.takeDown(due.second)
            poster().dismissed(due.second)
        }
    }
}
