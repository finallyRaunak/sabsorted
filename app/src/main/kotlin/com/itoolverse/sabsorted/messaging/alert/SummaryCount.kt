// The one alert that counts the messages with no alert of their own. It knows which of them it has told: those
// that a listed summary counted. Only those are noted as alerted. The worker's.

package com.itoolverse.sabsorted.messaging.alert

private const val RETRY_MS = 500L
private const val TRIES = 5

/**
 * A loud summary may only be slow to show, and posted again it would sound twice. One still not seen after this
 * may have been shed, and is posted loud once more; after that only silently, until one is seen.
 */
private const val LOUD_RETRY_MS = 2_000L
private const val LOUD_POSTS = 2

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

    /** What the word of a tap or a swipe of the summary now out is told with: a loud one has a new one. */
    private var heard: Long? = null
    private var postedAt = 0L

    /** Since when no list could be had. */
    private var blindSince: Long? = null
    private var tries = 0
    private var mustCancel = false

    /** The loud posts since a summary was last seen listed, and what they counted. */
    private var loudPosts = 0
    private val voiced = mutableSetOf<String>()

    /** The last posting was loud. */
    private var isLoudOut = false

    /** It would not show: nothing that is showing gives way for it. */
    var isGivenUp = false
        private set

    /** The stamp of one that was given up and has not been seen listed since, nor any after it. */
    private var unshown: Long? = null

    /** It cannot be counted on to tell of anything. */
    val isUnshown get() = unshown != null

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
    fun isStillToTell(tag: String) = desk.isSummaryAllowed && counted[tag]?.isTold == false && !isGivenUp

    /** A new run of the worker tries again what was given up. */
    fun start() {
        if (tries >= TRIES) said = emptySet()
        tries = 0
        isGivenUp = false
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
                // One still to be heard stays so, however it is counted again.
                isLoud = isLoud || old?.isLoud == true,
                wasShown = wasShown || old?.wasShown == true,
            )
        tries = 0
        isGivenUp = false
        // Counted anew, it has yet to be told, also when the last posting stood for it: posted again, whatever
        // is counted by then.
        if (tag in said) said = emptySet()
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

    /** What was found of the phone when one would not show no longer holds. */
    fun startAfresh() {
        if (unshown == null) return
        unshown = null
        isGivenUp = false
        tries = 0
        forgetSounds()
    }

    /**
     * The person swiped or tapped the summary stamped [word]: what it had told is settled. The rest is told anew,
     * unless a newer one has rung since: that one stays.
     */
    fun dismissed(word: Long) {
        // They have seen one, so it does show.
        unshown = null
        settleTold(word)
        val newest = heard ?: desk.listed(SUMMARY_TAG)?.heard
        if (newest != null && word < newest) return
        heard = null
        said = emptySet()
        stamp = null
        tries = 0
        mustCancel = counted.isEmpty()
        desk.view.removeAll { it.tag == SUMMARY_TAG }
    }

    private fun settleTold(word: Long = Long.MAX_VALUE) {
        counted.values.filter { it.isTold && it.toldAs <= word }.forEach {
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
        blindSince = null
        val shown = desk.listed(SUMMARY_TAG)
        // After a process start the listed one says which it is.
        if (heard == null) heard = shown?.heard
        if (isNew) {
            isNew = false
            // Gone while no process lived: the person has done with what it had told.
            if (shown == null) {
                settleTold()
            } else {
                counted.values.filter { it.isTold }.forEach { note(it, leavesOnFailure = false) }
            }
        }
        // Seen after all: the next change to it is waited for as long as the first was.
        if (shown != null && unshown?.let { shown.stamp >= it } == true) {
            // It is also told of now: nothing else would, with its tries given back.
            stamp = stamp ?: unshown
            unshown = null
            tries = 0
        }
        val wanted = stamp ?: return
        if (shown == null || shown.stamp < wanted) return
        told(shown.heard)
    }

    private fun told(toldAs: Long) {
        stamp = null
        isGivenUp = false
        unshown = null
        tries = 0
        val heard = voiced.toSet()
        forgetSounds()
        said.mapNotNull { counted[it] }.filter { !it.isTold }.forEach {
            // One that is to be heard and was in no loud post is told by the next.
            if (it.isLoud && it.tag !in heard) {
                said = emptySet()
                return@forEach
            }
            val told = it.copy(isTold = true, isLoud = false, toldAs = toldAs)
            counted[it.tag] = told
            isUnsaved = true
            note(told)
        }
    }

    private fun forgetSounds() {
        loudPosts = 0
        voiced.clear()
        isLoudOut = false
    }

    fun runBlind() {
        val since = blindSince ?: desk.clock.now().also { blindSince = it }
        if (stamp != null && desk.clock.now() - since >= RETRY_MS * TRIES) giveUp(AlertEnd.NOT_SHOWING)
    }

    /** Writes the file if the count has changed. What is in memory stands whether or not that works. */
    fun save(): Boolean {
        if (!isUnsaved) return false
        isUnsaved = false
        quietly(false) { file.write(SummaryState(counted.values.toList())) }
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

            // A loud one not yet seen is given its time, also when the count has changed since.
            stamp != null && desk.clock.now() - postedAt < (if (isLoudOut) LOUD_RETRY_MS else RETRY_MS) -> {
                if (!isLoudOut && said != counted.keys) post() else false
            }

            said != counted.keys -> {
                post()
            }

            // All that could be told is told, or it was given up: whoever still waits hears that.
            stamp == null -> {
                finishWaiting(AlertEnd.NOT_SHOWING)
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
        val loud = counted.values.filter { it.isLoud && !it.isTold }
        isLoudOut = loud.isNotEmpty() && loudPosts < LOUD_POSTS
        // With no place left Android drops it for certain: that was no noise, and nobody was told.
        val isDropped = desk.listed(SUMMARY_TAG) == null && desk.view.size >= desk.limit
        if (isLoudOut && !isDropped) {
            loudPosts++
            voiced.addAll(loud.map { it.tag })
        }
        // Android may hold one that no look shows: without saying so again it would not be heard over that.
        val posting = posting(sound = isLoudOut, again = isLoudOut)
        said = counted.keys.toSet()
        stamp = posting.stamp
        heard = posting.heard
        postedAt = desk.clock.now()
        tries++
        desk.post(posting)
        return true
    }

    fun posting(
        sound: Boolean = false,
        again: Boolean = false,
    ): Posting.Summary {
        val stamp = desk.stamp()
        return Posting.Summary(
            count = counted.size,
            listDateMs = counted.values.maxOfOrNull { it.listDateMs } ?: 0,
            sound = sound,
            stamp = stamp,
            again = again,
            heard = if (sound) stamp else heard ?: stamp,
        )
    }

    // Cancelled also when no look shows it: it may be on its way.
    private fun clear(): Boolean {
        val isThere = mustCancel || stamp != null || desk.listed(SUMMARY_TAG) != null
        mustCancel = false
        stamp = null
        heard = null
        said = emptySet()
        forgetSounds()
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
        heard = null
        said = emptySet()
        forgetSounds()
        finishWaiting(AlertEnd.NOT_ALLOWED)
    }

    private fun giveUp(end: AlertEnd) {
        unshown = stamp
        stamp = null
        tries = TRIES
        isGivenUp = true
        keepShowing()
        finishWaiting(end)
    }

    // What was to give way for it stays on the screen, as alerted by its own alert.
    private fun keepShowing() {
        counted.values.filter { !it.isTold }.forEach {
            val listed = desk.listed(it.tag) ?: return@forEach
            desk.leaving.remove(it.tag)
            drop(it.tag)
            desk.notes.owe(it.tag, desk.rank(listed))
            settled(it.tag, AlertEnd.SHOWING)
        }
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
