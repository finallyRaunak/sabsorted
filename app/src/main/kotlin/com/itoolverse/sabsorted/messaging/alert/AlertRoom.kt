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

    /** What the stored mark said of each alert asked about: whether it may go. */
    private val storedSays = mutableMapOf<String, Boolean>()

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
        val isKnown get() = listed || item?.isGone == true
    }

    fun start() {
        staying.clear()
        storedSays.clear()
    }

    /**
     * Whether a place may still be kept free for [item]: something is leaving, or another is next to give way. One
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
        return (listed + coming).filter { it.tag !in desk.leaving && it.tag !in staying }
    }

    /** What stays on the screen because the summary it was to give way for would not show. */
    private fun isKept(victim: Victim) = summary.isUnshown && victim.listed && isMessage(victim.tag)

    /**
     * Which of [among] gives way: the oldest ordinary alert, then problems, then the oldest code. Never a last
     * copy, and never [newestCode].
     */
    private fun next(
        among: List<Victim>,
        newestCode: String?,
    ): Victim? {
        val order = listOf(Kind.ORDINARY, Kind.PROBLEM, Kind.CODE)
        return among
            .filter { it.kind in order && it.tag != newestCode }
            .minWithOrNull(compareBy<Victim> { order.indexOf(it.kind) }.thenBy { it.rank })
    }

    private fun newestCode(among: List<Victim>) = among.filter { it.kind == Kind.CODE }.maxByOrNull { it.rank }?.tag

    /** Which gives way when the places kept free are taken. */
    private fun victim(): Victim? {
        if (places() <= most) return null
        val all = candidates()
        // None goes in the place of one that is kept, or a newer would go before an older.
        return next(all, newestCode(all))?.takeUnless(::isKept)
    }

    // Whether the summary takes over what gives way, to count it.
    private fun isSummaryTaking() = desk.isSummaryAllowed && !summary.isUnshown

    // Alerted, as far as this process knows by itself: noted, or about to be.
    private fun isTold(tag: String) = desk.notes.isWritten(tag) || desk.notes.isOwed(tag)

    // On the word of no number, only one that will not go untold: no problem, which no summary counts, and with no
    // summary to take it over only one alerted, or of whose note nothing can be learnt: a code matters more. One
    // not asked about yet may be such.
    private fun mayGoBlind(victim: Victim) =
        victim.kind != Kind.PROBLEM &&
            (isSummaryTaking() || isTold(victim.tag) || storedSays[victim.tag] != false)

    /**
     * Asks the store about the one that would give way to [item], when this process does not know it has been
     * alerted. One read, which is slow, at a time. False when there is nothing to ask.
     */
    fun askMark(item: Item): Boolean {
        val next = if (isFreeing() || isSummaryTaking()) null else victimFor(item, isBlind = true)?.tag
        val unknown = next?.takeUnless { isTold(it) || it in storedSays } ?: return false
        storedSays[unknown] = desk.isNoted(unknown) != false
        return true
    }

    // Only one that is listed frees a place. An older code never makes a newer one give way.
    private fun victimFor(
        item: Item,
        isBlind: Boolean,
    ): Victim? {
        val listed =
            candidates().filter {
                it.listed && it.tag != item.tag && !desk.board.isTouched(it.tag) && (!isBlind || mayGoBlind(it))
            }
        val isOlder = { other: Victim -> item.kind != Kind.CODE || other.kind != Kind.CODE || other.rank < item.rank }
        val newest = if (item.kind == Kind.CODE) null else newestCode(listed)
        return next(listed.filter(isOlder), newest)
    }

    /** Whether one is on its way out that is listed, so that a place comes free. */
    fun isFreeing() = desk.leaving.keys.any { desk.listed(it) != null }

    /** [isBlind]: a place seems to be free, and [item] was lost all the same. */
    fun canMakeRoomFor(
        item: Item,
        isBlind: Boolean,
    ) = isFreeing() || victimFor(item, isBlind) != null

    /** One step towards a place for [item], which is waiting for one now. */
    fun makeRoomFor(
        item: Item,
        isBlind: Boolean,
    ): Boolean {
        // One that is leaving already only has to go now.
        val leaving = desk.leaving.keys.firstOrNull { desk.listed(it) != null }
        if (leaving != null) {
            desk.pressing.add(leaving)
            return cancelPressing()
        }
        return tidyHeader() || victimFor(item, isBlind)?.let(::press) != null
    }

    // With a summary that will not show, one that was shown goes as that, and not to be counted.
    private fun press(victim: Victim) {
        if (if (isKept(victim)) giveShown(victim) else give(victim)) desk.pressing.add(victim.tag)
    }

    fun cancelPressing(): Boolean {
        val tag = desk.pressing.firstOrNull() ?: return false
        desk.pressing.remove(tag)
        if (desk.leaving.containsKey(tag)) cancelLeaving(tag)
        return true
    }

    /** One step towards the places kept free. False when there is nothing to do, or nothing yet. */
    fun makeRoom(): Boolean {
        val victim = victim()?.takeIf { it.isKnown && !desk.board.isTouched(it.tag) } ?: return false
        give(victim)
        return true
    }

    // False when it stays after all.
    @Suppress("ReturnCount") // Each a way for one to go.
    private fun give(victim: Victim): Boolean {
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
            stay(victim, owed)
            return false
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

    // It was shown, and no summary will count it: noted as alerted by its own alert, and then it goes.
    private fun giveShown(victim: Victim): Boolean {
        val tag = victim.tag
        val owed = desk.notes.drop(tag)
        if (!desk.notes.see(tag)) {
            stay(victim, owed)
            return false
        }
        summary.settled(tag, AlertEnd.SHOWING)
        val waited =
            desk.waiting
                .remove(tag)
                ?.dones
                .orEmpty()
        desk.finish(owed + waited, AlertEnd.SHOWING)
        desk.leaving[tag] = victim.group
        return true
    }

    private fun stay(
        victim: Victim,
        owed: List<(AlertEnd) -> Unit>,
    ) {
        staying.add(victim.tag)
        desk.notes.owe(victim.tag, victim.rank, owed)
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
        val isLoud =
            !victim.listed && victim.item?.posting?.isHeardByItself == true && !desk.notes.isWritten(victim.tag)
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
        cancelLeaving(tag)
        return true
    }

    private fun cancelLeaving(tag: String) {
        desk.leaving.remove(tag)
        if (!desk.board.isTouched(tag)) desk.cancel(tag)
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
