// Android drops a new notification over its limit without a word, so the app keeps one place free for the
// summary and makes room itself (DATA-16). Used with the poster's lock held.

package com.itoolverse.sabsorted.messaging.alert

private const val HEADER_WAIT_MS = 1_000L

internal class AlertRoom(
    private val desk: Desk,
    private val summary: SummaryCount,
) {
    /** What the places of the summary's own leaves to everything else. */
    val capacity get() = if (summary.isAllowed()) desk.limit - 1 else desk.limit

    private class Victim(
        val tag: String,
        val group: String?,
        val kind: Kind,
        val rank: Rank,
    )

    /** Places taken apart from the summary's and that of [except]: listed, or posted and not yet listed. */
    fun occupied(
        view: List<Shown>,
        except: String?,
    ): Int {
        val listed = view.mapNotNullTo(mutableSetOf()) { it.tag }
        val coming =
            desk.pending.values
                .filter { it.holdsPlace }
                .map { it.tag } + desk.headers.keys
        return view.count { it.tag != SUMMARY_TAG && (except == null || it.tag != except) } +
            coming.count { it !in listed && it != except }
    }

    /**
     * Has alerts give way to one of [kind] and [rank] until there is a place for it, or, with [force], at least
     * one. Ordinary ones go first, then problems, then codes: never a last copy, and never a code for anything
     * but a newer code, a last copy or the summary. False when there is no place and nothing may give way.
     */
    fun make(
        kind: Kind,
        rank: Rank,
        tag: String,
        force: Boolean = false,
        keep: String = tag,
    ): Boolean {
        val refused = mutableSetOf(tag, keep)
        var mustGo = force
        var isPlace: Boolean? = null
        while (isPlace == null) {
            val view = desk.view()
            val isFree = view != null && !mustGo && occupied(view, tag) < capacity
            val victim = if (view == null || isFree) null else pick(view, kind, rank, refused)
            if (victim == null) {
                isPlace = isFree
            } else {
                refused.add(victim.tag)
                if (giveWay(victim.tag, victim.group)) mustGo = false
            }
        }
        return isPlace
    }

    /** Listed, and those posted with a place and not yet listed. */
    private fun candidates(view: List<Shown>): List<Victim> {
        val listed =
            view.mapNotNull { shown ->
                shown.tag?.let { Victim(it, shown.group, kindOf(it, shown.isCode), desk.rank(shown)) }
            }
        val coming =
            desk.pending.values
                .filter { item -> item.holdsPlace && listed.none { it.tag == item.tag } }
                .map { Victim(it.tag, it.posting.group, it.kind, it.rank) }
        return listed + coming
    }

    private fun pick(
        view: List<Shown>,
        kind: Kind,
        rank: Rank,
        refused: Set<String>,
    ): Victim? {
        val all = candidates(view).filter { it.tag !in refused }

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
     * once the summary is listed. False when that first note failed: the alert then stays. With the summary
     * switched off the note is left as it is.
     */
    fun giveWay(
        tag: String,
        group: String?,
    ): Boolean {
        val item = desk.pending[tag]
        val isMessage = markedKey(tag) != null
        val counted = isMessage && summary.isAllowed()
        if (counted) {
            if (!desk.mark(tag, false)) return false
            val date = item?.posting?.listDateMs ?: listDate(tag)
            summary.add(tag, date, loud = false)
            item?.let { summary.await(setOf(tag), it.dones) }
        } else {
            item?.let { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        }
        desk.pending.remove(tag)
        desk.cancel(tag)
        group?.let(::dropHeaderIfAlone)
        return true
    }

    private fun listDate(tag: String) = desk.view()?.firstOrNull { it.tag == tag }?.listDateMs ?: 0

    /** Gives the chat of [item] its header, at the cost of an older ordinary alert if need be. */
    fun header(item: Item) {
        val message = item.posting as? Posting.Message
        val group = message?.group
        val chatKey = message?.alert?.chatKey
        if (group == null || chatKey == null) return
        val tag = HEADER_PREFIX + group
        val isThere = tag in desk.headers || desk.view()?.any { it.tag == tag } != false
        if (!isThere && make(Kind.ORDINARY, item.rank, tag, keep = item.tag)) {
            val header = Posting.Header(group, chatKey, message.listDateMs, desk.stamp())
            if (desk.post(header)) desk.headers[tag] = SentHeader(group, desk.clock.now())
        }
    }

    private fun dropHeaderIfAlone(group: String) {
        val view = desk.view() ?: return
        val tag = HEADER_PREFIX + group
        val hasChild =
            view.any { it.group == group && it.tag != tag && it.tag != null } ||
                desk.pending.values.any { it.posting.group == group }
        // Cancelling a header takes the whole group with it, so only one without children goes.
        if (!hasChild && (tag in desk.headers || view.any { it.tag == tag })) desk.cancel(tag)
    }

    fun tidyHeaders() {
        val view = desk.view() ?: return
        view.forEach { desk.headers.remove(it.tag) }
        // One not listed by now was dropped.
        desk.headers.values.removeAll { desk.clock.now() - it.at >= HEADER_WAIT_MS }
        val groups = view.filter { it.tag?.startsWith(HEADER_PREFIX) == true }.mapNotNull { it.group }
        (groups + desk.headers.values.map { it.group }).distinct().forEach(::dropHeaderIfAlone)
    }
}
