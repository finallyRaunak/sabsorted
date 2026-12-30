// Android drops a new notification over its limit without a word, so the app keeps one place free for the
// summary and makes room itself (DATA-16). The worker's.

package com.itoolverse.sabsorted.messaging.alert

internal class AlertRoom(
    private val desk: Desk,
    private val summary: SummaryCount,
) {
    /** What the place of the summary's own leaves to everything else. */
    val capacity get() = if (desk.isSummaryAllowed) desk.limit - 1 else desk.limit

    private class Victim(
        val tag: String,
        val group: String?,
        val kind: Kind,
        val rank: Rank,
    )

    /**
     * With more alerts than places, has one give way for [item], once. If nothing may give way to a message, it
     * is the one to go.
     */
    fun fit(item: Item) {
        if (item.hasGiven || desk.places() <= capacity) return
        item.hasGiven = giveOne(item.kind, item.rank, item.tag) ||
            (item.kind.isMessage && giveWay(item.tag, item.posting.group))
    }

    /**
     * Ordinary alerts give way first, then problems, then codes: never a last copy, and never a code for anything
     * but a newer code, a last copy or the summary. One that Android never took frees nothing: it goes too, but
     * is not the one. True when one that held a place went.
     */
    fun giveOne(
        kind: Kind,
        rank: Rank,
        tag: String,
    ): Boolean {
        val refused = mutableSetOf(tag)
        var isFreed = false
        var victim = pick(kind, rank, refused)
        while (victim != null && !isFreed) {
            val isHeld = desk.listed(victim.tag) != null || desk.pending[victim.tag]?.isDropped != true
            refused.add(victim.tag)
            isFreed = giveWay(victim.tag, victim.group) && isHeld
            if (!isFreed) victim = pick(kind, rank, refused)
        }
        return isFreed
    }

    /** Listed, and those posted and not yet listed. */
    private fun candidates(): List<Victim> {
        val listed =
            desk.view.mapNotNull { shown ->
                shown.tag?.let { Victim(it, shown.group, kindOf(it, shown.isCode), desk.rank(shown)) }
            }
        val coming =
            (desk.pending.values + desk.late.values)
                .filter { item -> !item.isUpdate && desk.listed(item.tag) == null }
                .map { Victim(it.tag, it.posting.group, it.kind, it.rank) }
        return listed + coming
    }

    private fun pick(
        kind: Kind,
        rank: Rank,
        refused: Set<String>,
    ): Victim? {
        val all = candidates().filter { it.tag !in refused }

        fun oldest(
            of: Kind,
            olderOnly: Boolean = false,
        ) = all.filter { it.kind == of && (!olderOnly || it.rank < rank) }.minByOrNull { it.rank }

        // Ordinary alerts give way first, then problems.
        fun other() = oldest(Kind.ORDINARY) ?: oldest(Kind.PROBLEM)

        return when (kind) {
            Kind.CODE -> {
                other() ?: oldest(Kind.CODE, olderOnly = true)
            }

            Kind.LAST_COPY -> {
                other() ?: oldest(Kind.CODE)
            }

            // The only code is not given up for a count of one.
            Kind.SUMMARY -> {
                other() ?: oldest(Kind.CODE).takeIf { all.count { it.kind == Kind.CODE } > 1 }
            }

            Kind.ORDINARY -> {
                oldest(Kind.ORDINARY, olderOnly = true)
            }

            else -> {
                oldest(Kind.ORDINARY)
            }
        }
    }

    /**
     * Takes an alert down. A message is first noted as not alerted and counted in the summary, and noted again
     * once the summary is listed. False, and the alert stays, when that first note failed or a caller has posted
     * the tag meanwhile.
     */
    private fun giveWay(
        tag: String,
        group: String?,
    ): Boolean {
        val isCounted = markedKey(tag) != null && desk.isSummaryAllowed
        // Looked at before the note, so none is made for a newer post, and again after it.
        val isFree =
            !desk.board.isTouched(tag) &&
                (!isCounted || desk.mark(tag, false)) &&
                !desk.board.isTouched(tag)
        if (!isFree) return false
        val item = desk.pending[tag] ?: desk.late[tag]
        if (isCounted) count(tag, item) else leaveOut(tag, item)
        desk.pending.remove(tag)
        desk.cancel(tag)
        group?.let(::dropHeaderIfAlone)
        return true
    }

    // One that is waited for no longer was confirmed, so it has been heard.
    private fun count(
        tag: String,
        item: Item?,
    ) {
        val hasSounded = item?.hasSounded ?: true
        val date = item?.posting?.listDateMs ?: desk.listed(tag)?.listDateMs ?: 0
        item?.let { summary.await(setOf(tag), it.dones) }
        summary.add(tag, date, item != null && item.wantsSound && !hasSounded, hasSounded)
    }

    /** With the summary switched off, a message that had sounded counts as alerted, by the person's choice. */
    private fun leaveOut(
        tag: String,
        item: Item?,
    ) {
        val hasSounded = markedKey(tag) != null && item?.hasSounded != false
        if (hasSounded) desk.mark(tag, true)
        item?.let { desk.finish(it.dones, if (hasSounded) AlertEnd.SHOWING else AlertEnd.NOT_SHOWING) }
    }

    /** Gives the chat of [item] its header, when there is a free place. Nothing gives way for a header. */
    fun header(item: Item) {
        val message = item.posting as? Posting.Message
        val group = message?.group
        val chatKey = message?.alert?.chatKey
        if (group == null || chatKey == null) return
        val tag = HEADER_PREFIX + group
        if (tag in desk.headers || desk.listed(tag) != null || desk.places() + desk.headers.size >= capacity) return
        desk.headers[tag] = group
        desk.post(Posting.Header(group, chatKey, message.listDateMs, desk.stamp()))
    }

    private fun dropHeaderIfAlone(group: String) {
        val tag = HEADER_PREFIX + group
        val hasChild =
            desk.view.any { it.group == group && it.tag != tag && it.tag != null } ||
                desk.pending.values.any { it.posting.group == group } ||
                desk.board.isComing(group)
        // Cancelling a header takes the whole group with it, so only one without children goes.
        if (!hasChild && (tag in desk.headers || desk.listed(tag) != null)) desk.cancel(tag)
    }

    fun tidyHeaders() {
        desk.view.forEach { desk.headers.remove(it.tag) }
        val groups = desk.view.filter { it.tag?.startsWith(HEADER_PREFIX) == true }.mapNotNull { it.group }
        (groups + desk.headers.values).distinct().forEach(::dropHeaderIfAlone)
    }
}
