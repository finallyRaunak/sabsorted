// The one alert that counts the messages with no alert of their own. The worker's.

package com.itoolverse.sabsorted.messaging.alert

private const val RETRY_MS = 500L
private const val TRIES = 5

/** How often a note that will not take is tried before the message is left to be found again. */
private const val MARK_TRIES = 3

@Suppress("TooManyFunctions") // One small step each, over the same count.
internal class SummaryCount(
    private val desk: Desk,
    private val file: SummaryFile,
) {
    private var wasListed = false
    private val counted = LinkedHashMap<String, Counted>()
    private var isRead = false

    /** Counted in a summary that was listed: the person has been told of these. */
    private val told = mutableSetOf<String>()
    private val failedMarks = mutableMapOf<String, Int>()

    private class Waiting(
        val tags: MutableSet<String>,
        val dones: List<(AlertEnd) -> Unit>,
    )

    private val waiting = mutableListOf<Waiting>()

    /** The summary does not yet say what is counted. */
    private var isDirty = false
    private var isLoud = false
    private var hasGiven = false
    private var postedStamp: Long? = null
    private var postedAt = 0L
    private var tries = 0

    val isBusy get() = isDirty || postedStamp != null

    val tags: Set<String> get() = counted.keys

    /** What has been heard, by its own alert or by the summary. */
    val heard: Set<String> get() = counted.values.filter { it.hasSounded }.mapTo(mutableSetOf()) { it.tag }

    fun posting(
        sound: Boolean = false,
        again: Boolean = false,
    ) = Posting.Summary(
        count = counted.size,
        listDateMs = counted.values.maxOfOrNull { it.listDateMs } ?: 0,
        sound = sound,
        stamp = desk.stamp(),
        again = again,
    )

    /** [loud]: the summary is to sound for it. */
    fun add(
        tag: String,
        listDateMs: Long,
        loud: Boolean,
        hasSounded: Boolean,
    ) {
        read()
        val heardBefore = counted[tag]?.hasSounded == true
        counted[tag] = Counted(tag, listDateMs, isMarked = false, hasSounded = hasSounded || heardBefore)
        told.remove(tag)
        isLoud = isLoud || (loud && !heardBefore)
        changed()
    }

    /** [dones] are told how it went with [tags], once the summary is listed or given up. */
    fun await(
        tags: Set<String>,
        dones: List<(AlertEnd) -> Unit>,
    ) {
        waiting.add(Waiting(tags.toMutableSet(), dones.toList()))
    }

    /** [end] is what became of it, for whoever waits to hear. */
    fun forget(
        tag: String,
        end: AlertEnd,
    ) {
        read()
        waiting.toList().forEach {
            if (it.tags.remove(tag) && it.tags.isEmpty()) {
                waiting.remove(it)
                desk.finish(it.dones, end)
            }
        }
        if (counted.remove(tag) != null) changed()
    }

    /** The person swiped the summary away: all it counts is settled. */
    fun dismissed() {
        read()
        settle(counted.keys.toList())
        finishWaiting(AlertEnd.COUNTED)
        stop()
    }

    /** The same, found out without being told: only what a listed summary had counted. */
    fun notice() {
        read()
        if (!wasListed || desk.listed(SUMMARY_TAG) != null) return
        settle(counted.values.filter { it.isMarked || it.tag in told }.map { it.tag })
        isDirty = false
        save()
    }

    private fun settle(tags: List<String>) {
        tags.forEach {
            if (counted[it]?.isMarked == false) desk.mark(it, true)
            counted.remove(it)
        }
        wasListed = false
        save()
    }

    /** Brings the summary up to date and sees whether Android lists it. */
    fun step(room: AlertRoom) {
        read()
        if (!desk.isViewed) return giveUpWhenLate()
        takeOutShowing()
        if (!isBusy) return
        val posted = postedStamp ?: Long.MAX_VALUE
        when {
            counted.isEmpty() -> clear()
            !desk.isSummaryAllowed -> end(AlertEnd.NOT_ALLOWED)
            isDirty -> post(room)
            desk.view.any { it.tag == SUMMARY_TAG && it.stamp >= posted } -> confirmed()
            desk.clock.now() - postedAt < RETRY_MS -> Unit
            tries < TRIES -> post(room)
            else -> end(AlertEnd.NOT_SHOWING)
        }
    }

    // An alert that Android listed late is not counted: it is showing.
    private fun takeOutShowing() {
        val late = counted.keys.filter { desk.listed(it) != null && it !in desk.pending }
        late.forEach { tag ->
            if (counted[tag]?.isMarked == false) desk.mark(tag, true)
            forget(tag, AlertEnd.SHOWING)
        }
    }

    private fun post(room: AlertRoom) {
        val isListed = desk.listed(SUMMARY_TAG) != null
        // It takes the place kept for it. With that taken too, one alert gives way.
        val isFull = !isListed && desk.places() >= desk.limit
        if (isFull && !hasGiven) hasGiven = room.giveOne(Kind.SUMMARY, Rank(null, Long.MAX_VALUE), SUMMARY_TAG)
        tries = if (isDirty) 1 else tries + 1
        val posting = posting(sound = isLoud, again = isLoud && isListed)
        isDirty = false
        postedStamp = posting.stamp
        postedAt = desk.clock.now()
        desk.post(posting)
        // It sounds once. One that Android was sure to drop has not.
        if (isLoud && (isListed || desk.places() < desk.limit)) {
            isLoud = false
            counted.replaceAll { _, entry -> entry.copy(hasSounded = true) }
            save()
        }
    }

    private fun confirmed() {
        wasListed = true
        postedStamp = null
        hasGiven = false
        told.addAll(counted.keys)
        counted.values.filter { !it.isMarked }.forEach(::note)
        save()
        finishWaiting(AlertEnd.COUNTED)
    }

    // A note that fails is tried with the next posting, a few times; then the message is left to be found again.
    private fun note(entry: Counted) {
        if (desk.mark(entry.tag, true)) {
            counted[entry.tag] = entry.copy(isMarked = true)
            return
        }
        val failed = (failedMarks[entry.tag] ?: 0) + 1
        failedMarks[entry.tag] = failed
        if (failed >= MARK_TRIES) counted.remove(entry.tag)
        isDirty = true
    }

    private fun clear() {
        desk.cancel(SUMMARY_TAG)
        wasListed = false
        save()
        finishWaiting(AlertEnd.NOT_SHOWING)
        stop()
    }

    private fun end(end: AlertEnd) {
        // Switched off: what was never alerted is not kept for a count that cannot come.
        if (end == AlertEnd.NOT_ALLOWED) counted.values.removeAll { !it.isMarked }
        save()
        finishWaiting(end)
        stop()
    }

    private fun giveUpWhenLate() {
        if (isBusy && desk.clock.now() - postedAt >= RETRY_MS * TRIES) end(AlertEnd.NOT_SHOWING)
    }

    fun stop() {
        isDirty = false
        isLoud = false
        hasGiven = false
        postedStamp = null
    }

    fun finishWaiting(end: AlertEnd) {
        waiting.forEach { desk.finish(it.dones, end) }
        waiting.clear()
    }

    private fun changed() {
        isDirty = true
        save()
    }

    private fun read() {
        if (isRead) return
        isRead = true
        val state = quietly(SummaryState()) { file.read() }
        wasListed = state.wasListed
        state.counted.forEach { counted[it.tag] = it }
        // An ended process may have left the note of one that the summary showing now counts.
        isDirty = wasListed && counted.values.any { !it.isMarked }
    }

    // What is in memory stands while the process lives, whether or not it could be written.
    private fun save() {
        quietly(false) { file.write(SummaryState(wasListed, counted.values.toList())) }
    }
}
