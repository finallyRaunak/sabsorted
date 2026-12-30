// The one alert that counts the messages with no alert of their own. It knows which of them it has told: those
// that a listed summary counted. Only those are noted as alerted. The worker's.

package com.itoolverse.sabsorted.messaging.alert

private const val RETRY_MS = 500L
private const val TRIES = 5

@Suppress("TooManyFunctions") // One small step each, over the same count.
internal class SummaryCount(
    private val desk: Desk,
    private val file: SummaryFile,
) {
    private val counted = LinkedHashMap<String, Counted>()
    private var isRead = false

    /** An earlier process left the file and no look has been had yet. */
    private var isNew = true
    private var isUnsaved = false

    /** What the last posting counted, and its stamp while it is not seen listed. */
    private var said = emptySet<String>()
    private var stamp: Long? = null
    private var postedAt = 0L
    private var tries = 0
    private var mustCancel = false

    private class Waiting(
        val tags: MutableSet<String>,
        val dones: List<(AlertEnd) -> Unit>,
    )

    private val waiting = mutableListOf<Waiting>()

    val tags: List<String> get() = counted.keys.toList()

    val isAwaiting get() = stamp != null

    fun isCounted(tag: String) = tag in counted

    fun isTold(tag: String) = counted[tag]?.isTold == true

    /** Whether a summary that tells of [tag] may still come. */
    fun isStillToTell(tag: String) = desk.isSummaryAllowed && counted[tag]?.isTold == false && tries < TRIES

    /** A new run of the worker tries again what was given up. */
    fun start() {
        if (tries >= TRIES) said = emptySet()
        tries = 0
    }

    fun read() {
        if (isRead) return
        isRead = true
        val state = quietly(SummaryState()) { file.read() }
        state.counted.forEach { counted[it.tag] = it }
        share()
    }

    fun add(
        tag: String,
        listDateMs: Long,
        isLoud: Boolean,
        wasShown: Boolean,
    ) {
        val old = counted[tag]
        counted[tag] =
            Counted(
                tag,
                listDateMs,
                isTold = false,
                isLoud = isLoud,
                wasShown = wasShown || old?.wasShown == true,
            )
        tries = 0
        changed()
    }

    /** [dones] are told how it went with [tags], once the summary is listed or given up. */
    fun await(
        tags: Set<String>,
        dones: List<(AlertEnd) -> Unit>,
    ) {
        if (dones.isNotEmpty()) waiting.add(Waiting(tags.toMutableSet(), dones.toList()))
    }

    /** [end] is what became of [tag], for whoever waits to hear. */
    fun settled(
        tag: String,
        end: AlertEnd,
    ) {
        waiting.toList().forEach {
            if (it.tags.remove(tag) && it.tags.isEmpty()) {
                waiting.remove(it)
                desk.finish(it.dones, end)
            }
        }
    }

    /** [tag] leaves the count. Those waiting for it are left to whoever took it. */
    fun drop(tag: String) {
        if (counted.remove(tag) != null) changed()
    }

    fun remove(
        tag: String,
        end: AlertEnd,
    ) {
        drop(tag)
        settled(tag, end)
    }

    /** The person swiped or tapped the summary: what it had told is settled, the rest is told anew. */
    fun dismissed() {
        settleTold()
        said = emptySet()
        stamp = null
        tries = 0
        mustCancel = counted.isEmpty()
        desk.view.removeAll { it.tag == SUMMARY_TAG }
    }

    private fun settleTold() {
        counted.values.filter { it.isTold }.forEach {
            drop(it.tag)
            note(it)
        }
    }

    // A note that will not take leaves the message not alerted, and out of the count, to be found again. Not
    // so for one an earlier process told: it may be noted already, and then only the count says where it is.
    private fun note(
        entry: Counted,
        leavesOnFailure: Boolean = true,
    ) {
        val rank = Rank(desk.received[entry.tag], entry.listDateMs)
        desk.notes.owe(entry.tag, rank, end = AlertEnd.COUNTED, hadOwnAlert = entry.wasShown) {
            if (!it && leavesOnFailure) drop(entry.tag)
            settled(entry.tag, AlertEnd.COUNTED)
        }
    }

    /** Takes in what a look at the list says of the summary. */
    fun look() {
        val shown = desk.listed(SUMMARY_TAG)
        if (isNew) {
            isNew = false
            // Gone while no process lived: the person has done with what it had told.
            if (shown == null) {
                settleTold()
            } else {
                counted.values.filter { it.isTold }.forEach { note(it, leavesOnFailure = false) }
            }
        }
        val wanted = stamp ?: return
        if (shown == null || shown.stamp < wanted) return
        stamp = null
        said.mapNotNull { counted[it] }.filter { !it.isTold }.forEach {
            val told = it.copy(isTold = true, isLoud = false)
            counted[it.tag] = told
            isUnsaved = true
            note(told)
        }
    }

    fun runBlind() {
        if (stamp != null && desk.clock.now() - postedAt >= RETRY_MS * TRIES) giveUp(AlertEnd.NOT_SHOWING)
    }

    /** Writes the file if the count has changed. What is in memory stands whether or not that works. */
    fun save(): Boolean {
        if (!isUnsaved) return false
        isUnsaved = false
        val isListed = desk.listed(SUMMARY_TAG) != null
        quietly(false) { file.write(SummaryState(isListed, counted.values.toList())) }
        return true
    }

    /** Brings the summary up to date. False when there is nothing to do, or nothing yet. */
    fun step(): Boolean =
        when {
            counted.isEmpty() -> {
                clear()
            }

            !desk.isSummaryAllowed -> {
                switchedOff()
                false
            }

            said != counted.keys -> {
                post()
            }

            stamp == null || desk.clock.now() - postedAt < RETRY_MS -> {
                false
            }

            tries < TRIES -> {
                post()
            }

            else -> {
                giveUp(AlertEnd.NOT_SHOWING)
                false
            }
        }

    private fun post(): Boolean {
        val isLoud = counted.values.any { it.isLoud && !it.isTold }
        val posting = posting(sound = isLoud, again = isLoud && desk.listed(SUMMARY_TAG) != null)
        said = counted.keys.toSet()
        stamp = posting.stamp
        postedAt = desk.clock.now()
        tries++
        desk.post(posting)
        return true
    }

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

    // Cancelled also when no look shows it: it may be on its way.
    private fun clear(): Boolean {
        val isThere = mustCancel || stamp != null || desk.listed(SUMMARY_TAG) != null
        mustCancel = false
        stamp = null
        said = emptySet()
        if (isThere) desk.cancel(SUMMARY_TAG)
        finishWaiting(AlertEnd.NOT_SHOWING)
        return isThere
    }

    // What was not told is not kept for a count that cannot come. What had shown stays noted as alerted.
    private fun switchedOff() {
        counted.values.filter { !it.isTold }.forEach {
            drop(it.tag)
            if (it.wasShown && it.tag !in desk.silent) note(it)
            settled(it.tag, AlertEnd.NOT_ALLOWED)
        }
        stamp = null
        said = emptySet()
        finishWaiting(AlertEnd.NOT_ALLOWED)
    }

    private fun giveUp(end: AlertEnd) {
        stamp = null
        tries = TRIES
        finishWaiting(end)
    }

    fun finishWaiting(end: AlertEnd) {
        waiting.forEach { desk.finish(it.dones, end) }
        waiting.clear()
    }

    private fun changed() {
        isUnsaved = true
        share()
    }

    private fun share() = desk.board.counts(counted.keys.toSet())
}
