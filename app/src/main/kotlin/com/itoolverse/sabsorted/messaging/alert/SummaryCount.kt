// The one alert that counts the messages with no alert of their own. Used with the poster's lock held.

package com.itoolverse.sabsorted.messaging.alert

private const val RETRY_MS = 500L
private const val TRIES = 5

@Suppress("TooManyFunctions") // One small step each, over the same count.
internal class SummaryCount(
    private val desk: Desk,
    private val file: SummaryFile,
) {
    private var wasListed = false
    private val counted = LinkedHashMap<String, Counted>()
    private var isRead = false

    private class Waiting(
        val tags: MutableSet<String>,
        val dones: List<(AlertEnd) -> Unit>,
    )

    private val waiting = mutableListOf<Waiting>()

    /** The summary does not yet say what is counted. */
    private var isDirty = false
    private var isLoud = false
    private var postedStamp: Long? = null
    private var postedAt = 0L
    private var tries = 0

    val isBusy get() = isDirty || postedStamp != null

    fun isAllowed() = desk.allowed(posting())

    fun add(
        tag: String,
        listDateMs: Long,
        loud: Boolean,
    ) {
        read()
        counted[tag] = Counted(tag, listDateMs, isMarked = false)
        isLoud = isLoud || loud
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

    /** Drops what a summary stood for that the person has cleared. */
    fun notice(view: List<Shown>) {
        read()
        if (!wasListed || view.any { it.tag == SUMMARY_TAG }) return
        counted.values.removeAll { it.isMarked }
        wasListed = false
        isDirty = isDirty && counted.isNotEmpty()
        save()
    }

    /** Brings the summary up to date and sees whether Android lists it. */
    fun step(room: AlertRoom) {
        read()
        val view = desk.view() ?: return giveUpWhenLate()
        takeOutShowing(view)
        if (!isBusy) return
        when {
            counted.isEmpty() -> clear()
            !isAllowed() -> end(AlertEnd.NOT_ALLOWED)
            isDirty -> post(room, view)
            view.any { it.tag == SUMMARY_TAG && it.stamp >= (postedStamp ?: Long.MAX_VALUE) } -> confirmed()
            desk.clock.now() - postedAt < RETRY_MS -> Unit
            tries < TRIES -> post(room, view)
            else -> end(AlertEnd.NOT_SHOWING)
        }
    }

    // An alert that Android listed late is not counted: it is showing.
    private fun takeOutShowing(view: List<Shown>) {
        val showing = view.mapNotNullTo(mutableSetOf()) { it.tag }
        val late = counted.keys.filter { it in showing && it !in desk.pending }
        late.forEach { tag ->
            if (counted[tag]?.isMarked == false) desk.mark(tag, true)
            forget(tag, AlertEnd.SHOWING)
        }
    }

    private fun post(
        room: AlertRoom,
        view: List<Shown>,
    ) {
        val isListed = view.any { it.tag == SUMMARY_TAG }
        // It takes the place kept for it. With that taken too, or after a first try that went unlisted, one
        // alert gives way, and the count changes with it.
        // Once a round, or a summary that never lists would take every alert down.
        val isShort = !isListed && (view.size >= desk.limit || (!isDirty && tries == 1))
        tries = if (isDirty) 1 else tries + 1
        if (isShort) room.make(Kind.SUMMARY, Rank(null, Long.MAX_VALUE), SUMMARY_TAG, force = true)
        // One that shows already rings again for what was added to it.
        val posting = posting(again = isLoud && isListed)
        isDirty = false
        postedStamp = posting.stamp
        postedAt = desk.clock.now()
        desk.post(posting)
    }

    private fun posting(again: Boolean = false) =
        Posting.Summary(
            count = counted.size,
            listDateMs = counted.values.maxOfOrNull { it.listDateMs } ?: 0,
            sound = isLoud,
            stamp = desk.stamp(),
            again = again,
        )

    private fun confirmed() {
        wasListed = true
        counted.values.filter { !it.isMarked }.forEach {
            if (desk.mark(it.tag, true)) counted[it.tag] = it.copy(isMarked = true)
        }
        save()
        finishWaiting(AlertEnd.COUNTED)
        postedStamp = null
        isLoud = false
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

    private fun stop() {
        isDirty = false
        isLoud = false
        postedStamp = null
    }

    private fun finishWaiting(end: AlertEnd) {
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
        val state = runCatching { file.read() }.getOrDefault(SummaryState())
        wasListed = state.wasListed
        state.counted.forEach { counted[it.tag] = it }
    }

    // What is in memory stands while the process lives, whether or not it could be written.
    private fun save() {
        runCatching { file.write(SummaryState(wasListed, counted.values.toList())) }
    }
}
