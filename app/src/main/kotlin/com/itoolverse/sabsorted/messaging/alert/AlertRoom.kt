// Android drops a new notification over its limit without a word, so places are kept free ahead of what
// arrives next, and one for the summary (DATA-16). The worker's.

package com.itoolverse.sabsorted.messaging.alert

private const val SPARE_PART = 5

/** How long a header posted and not yet listed is taken to be on its way. */
private const val HEADER_MS = 500L

@Suppress("TooManyFunctions") // One small step each, over the same places.
internal class AlertRoom(
    private val desk: Desk,
    private val summary: SummaryCount,
) {
    /** What messages, headers and problems may take: a fifth is kept free, and the summary's place. */
    val most = desk.limit - desk.limit / SPARE_PART - 1

    /** Those that could not be noted as not alerted, so they stay. */
    private val staying = mutableSetOf<String>()

    /** Groups whose header was posted, and when. */
    private val headed = mutableMapOf<String, Long>()

    @Suppress("LongParameterList") // What one is chosen by.
    private class Victim(
        val tag: String,
        val group: String?,
        val kind: Kind,
        val rank: Rank,
        val listDateMs: Long,
        val listed: Boolean,
        val item: Item?,
    ) {
        /** Listed, or never taken by Android: what becomes of it is known. */
        val isKnown get() = listed || item?.isDropped == true
    }

    fun start() = staying.clear()

    /**
     * Whether a place may still be made for [item]: something is leaving, or another is next to give way. One
     * that is itself next, and of which nothing is known, has nothing to wait for.
     */
    fun canMakeRoom(item: Item) = desk.leaving.isNotEmpty() || victim()?.let { it.tag != item.tag } == true

    // Listed, or posted and waiting for a place. A header counts only once listed: it may have been dropped,
    // and nothing is taken down for one on its way.
    private fun places(): Int {
        val listed = desk.view.count { it.tag != SUMMARY_TAG && it.tag !in desk.leaving }
        return listed + desk.waiting.values.count { !it.isUpdate && desk.listed(it.tag) == null }
    }

    private fun headersComing() =
        headed.count { (group, at) ->
            desk.clock.now() - at < HEADER_MS && desk.listed(HEADER_PREFIX + group) == null
        }

    private fun candidates(): List<Victim> {
        val listed =
            desk.view.mapNotNull { shown ->
                val tag = shown.tag ?: return@mapNotNull null
                val kind = kindOf(tag, shown.isCode)
                val item = desk.waiting[tag]
                Victim(tag, shown.group, item?.kind ?: kind, desk.rank(shown), shown.listDateMs, true, item)
            }
        val coming =
            desk.waiting.values
                .filter { !it.isUpdate && desk.listed(it.tag) == null }
                .map { Victim(it.tag, it.posting.group, it.kind, it.rank, it.posting.listDateMs, false, it) }
        return (listed + coming).filter {
            it.tag !in desk.leaving && it.tag !in staying &&
                !(summary.isGivenUp && it.listed && isMessage(it.tag))
        }
    }

    /**
     * Which gives way when there are too many: the oldest ordinary alert, then problems, then the oldest code.
     * Never a last copy, and never the newest code.
     */
    private fun victim(): Victim? {
        if (places() <= most) return null
        val all = candidates()
        val newestCode = all.filter { it.kind == Kind.CODE }.maxByOrNull { it.rank }?.tag
        val order = listOf(Kind.ORDINARY, Kind.PROBLEM, Kind.CODE)
        return all
            .filter { it.kind in order && it.tag != newestCode }
            .minWithOrNull(compareBy<Victim> { order.indexOf(it.kind) }.thenBy { it.rank })
    }

    /** One step towards the places kept free. False when there is nothing to do, or nothing yet. */
    @Suppress("ReturnCount") // Each a state in which there is no more to do.
    fun makeRoom(): Boolean {
        val victim = victim()?.takeIf { it.isKnown && !desk.board.isTouched(it.tag) } ?: return false
        val tag = victim.tag
        val isCounted = isMessage(tag) && desk.isSummaryAllowed
        // Noted as not alerted before anything else, so that a death in between leaves it to be found.
        // With the summary off, only one that had sounded may stay noted as alerted.
        val needsNote =
            if (isCounted) {
                victim.listed || desk.notes.isWritten(tag)
            } else {
                tag in desk.silent && desk.notes.isWritten(tag)
            }
        val owed = desk.notes.drop(tag)
        // Whoever waited for a summary to tell of it has seen it listed by now.
        if (owed.isNotEmpty() || victim.listed) summary.settled(tag, AlertEnd.SHOWING)
        if (needsNote && !unsee(tag, owed)) {
            staying.add(tag)
            desk.notes.owe(tag, victim.rank, owed)
            return true
        }
        val waited =
            desk.waiting
                .remove(tag)
                ?.dones
                .orEmpty()
        val dones = owed + waited
        desk.leaving[tag] = victim.group
        if (isCounted) {
            count(victim, dones)
        } else {
            leaveOut(victim, dones)
        }
        return true
    }

    // An Error on the way to the store must not take along those who wait, who are in no list just now.
    private fun unsee(
        tag: String,
        owed: List<(AlertEnd) -> Unit>,
    ): Boolean {
        var isBack = false
        try {
            return desk.notes.unsee(tag).also { isBack = true }
        } finally {
            if (!isBack) desk.finish(owed, AlertEnd.NOT_SHOWING)
        }
    }

    private fun count(
        victim: Victim,
        dones: List<(AlertEnd) -> Unit>,
    ) {
        val isLoud = !victim.listed && victim.item?.posting?.sound == true && !desk.notes.isWritten(victim.tag)
        summary.add(victim.tag, victim.listDateMs, isLoud, wasShown = victim.listed)
        summary.await(setOf(victim.tag), dones)
    }

    // With the summary switched off, a message that was showing counts as alerted, by the person's choice.
    private fun leaveOut(
        victim: Victim,
        dones: List<(AlertEnd) -> Unit>,
    ) {
        if (victim.listed && victim.tag !in desk.silent) {
            desk.notes.owe(victim.tag, victim.rank, dones)
        } else {
            desk.finish(dones, AlertEnd.NOT_SHOWING)
        }
    }

    /**
     * Cancels one that gives way, once the summary that counts it is listed, or at once when there is nothing to
     * wait for, or all Android's places are taken and the summary or a code has none.
     */
    @Suppress("ReturnCount") // Each a state in which there is no more to do.
    fun cancelReady(): Boolean {
        val isNoPlace =
            desk.view.size >= desk.limit &&
                (desk.listed(SUMMARY_TAG) == null || desk.waiting.values.any(::isShutOut))
        val tag =
            desk.leaving.keys.firstOrNull {
                desk.listed(it) == null || isNoPlace || !summary.isStillToTell(it)
            } ?: return false
        desk.leaving.remove(tag)
        if (desk.board.isTouched(tag)) return true
        desk.cancel(tag)
        return true
    }

    private fun isShutOut(item: Item) =
        (item.kind == Kind.CODE || item.kind == Kind.LAST_COPY) && desk.listed(item.tag) == null

    // Cancelling a header takes its whole group with it, so only one with no alert left goes.
    private fun hasChild(group: String) =
        desk.view.any { it.group == group && it.tag != HEADER_PREFIX + group && it.tag != null } ||
            desk.waiting.values.any { it.posting.group == group } ||
            desk.board.isComing(group)

    /** Takes down one header that has no alert left. */
    fun tidyHeader(): Boolean {
        headed.keys.retainAll { hasChild(it) || desk.listed(HEADER_PREFIX + it) != null }
        val empty =
            desk.view.firstOrNull {
                it.tag?.startsWith(HEADER_PREFIX) == true && it.group?.let(::hasChild) == false
            } ?: return false
        desk.cancel(empty.tag.orEmpty())
        // One posted into the group just then may have gone with it.
        empty.group?.let { desk.crossed.addAll(desk.board.coming(it)) }
        headed.remove(empty.group)
        return true
    }

    /**
     * Gives one chat with two alerts or more its header, while less than half of the places are taken: it then
     * takes a place as an alert does, and nothing gives way at its posting.
     */
    @Suppress("ReturnCount") // Each a state in which there is no more to do.
    fun header(): Boolean {
        if ((places() + headersComing()) * 2 >= most) return false
        val children =
            desk.view
                .filter { it.tag != null && it.tag !in desk.leaving && kindOf(it.tag, it.isCode) != Kind.HEADER }
                .groupBy { it.group }
        val (group, alerts) =
            children.entries.firstOrNull { (group, alerts) ->
                alerts.size > 1 && group in desk.chats && group !in headed &&
                    desk.listed(HEADER_PREFIX + group) == null
            } ?: return false
        val name = group.orEmpty()
        val posting =
            Posting.Header(name, desk.chats.getValue(name), alerts.maxOf { it.listDateMs }, desk.stamp())
        headed[name] = desk.clock.now()
        if (desk.allowed(posting)) desk.post(posting)
        return true
    }
}
