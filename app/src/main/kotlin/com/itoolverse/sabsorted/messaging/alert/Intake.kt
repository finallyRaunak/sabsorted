// What the callers left, taken into the worker's state. Nothing here touches the phone.

package com.itoolverse.sabsorted.messaging.alert

@Suppress("TooManyFunctions") // One for each thing a caller can leave.
internal class Intake(
    private val desk: Desk,
    private val summary: SummaryCount,
) {
    fun takeIn() {
        desk.board.drain().forEach(::take)
        // Only a post still to come has to know that a cancel went before it.
        desk.crossed.retainAll(desk.board::isTouched)
    }

    private fun take(command: Command) {
        val tag = command.tag.orEmpty()
        when (command) {
            is Command.Posted -> posted(command.item)
            is Command.Updated -> updated(command)
            is Command.Removed -> removed(tag)
            is Command.Dismissed -> dismissed(tag, command.stamp)
            is Command.Settled -> desk.notes.owe(tag, rankNow(), command.dones, command.end)
            is Command.Missed -> missed(tag, command.dones)
            is Command.Count -> count(command)
        }
    }

    // For a note that no alert stands behind: it is as new as the newest.
    private fun rankNow() = Rank(desk.clock.now(), 0)

    private fun posted(item: Item) {
        desk.waiting[item.tag]?.let { old ->
            item.dones.addAll(0, old.dones)
            item.soundsAgain = item.soundsAgain || old.soundsAgain
            item.postedAt = maxOf(item.postedAt, old.postedAt)
        }
        // It has been heard already: what may cover it is replaced without a noise.
        if (desk.overtaken.remove(item.tag)) {
            item.soundsAgain = false
            item.isQuiet = true
        }
        // Callers judge a full phone by what was last seen. What is listed was taken all the same.
        if (item.isGone && desk.listed(item.tag) != null) item.postedAt = desk.clock.now()
        if (desk.crossed.remove(item.tag) && !item.isGone) owedAgain(item)
        // Removed or dismissed while it was on its way: the caller has cancelled it.
        if (desk.board.isUnwanted(item.tag)) {
            forsake(item)
            return
        }
        item.rank.receivedElapsedMs?.let { desk.received[item.tag] = it }
        val message = item.posting as? Posting.Message
        if (message != null) {
            if (message.sound) desk.silent.remove(item.tag) else desk.silent.add(item.tag)
        }
        message?.group?.let { group -> message.alert.chatKey?.let { desk.chats[group] = it } }
        desk.cancelled.remove(item.tag)
        desk.leaving.remove(item.tag)
        desk.late.remove(item.tag)
        desk.waiting[item.tag] = item
    }

    private fun forsake(item: Item) {
        desk.waiting.remove(item.tag)
        if (desk.board.isDismissed(item.tag)) {
            desk.notes.owe(item.tag, item.rank, item.dones)
        } else {
            desk.finish(item.dones, AlertEnd.NOT_SHOWING)
        }
    }

    /** A cancel may have taken it down after it was heard: should it not be listed, back at once, quietly. */
    private fun owedAgain(item: Item) {
        item.isQuiet = true
        item.postedAt = GONE
    }

    private fun updated(command: Command.Updated) {
        val posting = command.posting
        if (posting.tag in desk.leaving || desk.board.isUnwanted(posting.tag)) return
        val item =
            desk.waiting[posting.tag]
                ?: Item(posting, command.kind, Rank(desk.received[posting.tag], posting.listDateMs)).also {
                    it.isUpdate = true
                    desk.waiting[posting.tag] = it
                }
        item.posting = posting
        item.kind = command.kind
        if (command.isHanded) {
            // The worker took it down just then, and this may have brought it back: it is to be noted then.
            val isCancelled = desk.cancelled.remove(posting.tag)
            val isCrossed = desk.crossed.remove(posting.tag)
            item.wasTakenDown = item.wasTakenDown || isCancelled || isCrossed
            item.posts = 1
            item.postedAt = desk.clock.now()
        } else if (desk.listed(posting.tag) != null) {
            // Left to the worker to post, over what is listed: at once.
            item.posts = 0
        }
    }

    private fun removed(tag: String) {
        summary.remove(tag, AlertEnd.NOT_SHOWING)
        // A call made after the removal posts it again: that one stands, but the cancel may have hit it.
        if (!desk.board.isRemoved(tag)) {
            val item = desk.waiting[tag]
            if (item == null) desk.crossed.add(tag) else owedAgain(item)
            return
        }
        desk.waiting.remove(tag)?.let { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        desk.finish(desk.notes.drop(tag), AlertEnd.SHOWING)
        desk.leaving.remove(tag)
        desk.late.remove(tag)
        desk.cancelled.add(tag)
    }

    private fun dismissed(
        tag: String,
        stamp: Long,
    ) {
        if (tag == SUMMARY_TAG) {
            summary.dismissed(stamp)
            return
        }
        val item = desk.waiting.remove(tag)
        desk.leaving.remove(tag)
        desk.late.remove(tag)
        summary.remove(tag, AlertEnd.SHOWING)
        desk.notes.owe(tag, item?.rank ?: rankNow(), item?.dones.orEmpty())
        desk.view.removeAll { it.tag == tag }
        // Nothing of the app's is left on the screen.
        if (desk.isViewed && desk.view.none { it.tag?.startsWith(HEADER_PREFIX) == false }) summary.startAfresh()
    }

    private fun missed(
        tag: String,
        dones: List<(AlertEnd) -> Unit>,
    ) {
        val waiting = desk.waiting[tag]
        val listed = desk.listed(tag)
        when {
            summary.isTold(tag) -> desk.notes.owe(tag, rankNow(), dones, AlertEnd.COUNTED)

            summary.isCounted(tag) -> summary.await(setOf(tag), dones)

            tag in desk.notes.owing -> desk.notes.owe(tag, rankNow(), dones)

            // One that only waits for new content to show has been dealt with.
            waiting != null && !waiting.isUpdate -> waiting.dones.addAll(dones)

            listed != null -> desk.notes.owe(tag, desk.rank(listed), dones)

            else -> desk.finish(dones, AlertEnd.NOT_SHOWING)
        }
    }

    private fun count(command: Command.Count) {
        val messages = command.keys.map { it.first.tag to it.second }.filter { isMessage(it.first) }
        val (showing, others) = messages.partition { desk.listed(it.first) != null }
        val isNoneElse = others.isEmpty()
        showing.forEach { (tag, date) ->
            val dones = command.dones.takeIf { isNoneElse && tag == showing.last().first }.orEmpty()
            desk.notes.owe(tag, Rank(null, date), dones)
        }
        when {
            isNoneElse -> {
                if (showing.isEmpty()) desk.finish(command.dones, AlertEnd.COUNTED)
            }

            !desk.isSummaryAllowed -> {
                desk.finish(command.dones, AlertEnd.NOT_ALLOWED)
            }

            else -> {
                val silent = command.silent.mapTo(mutableSetOf()) { it.tag }
                others.forEach { (tag, date) -> summary.add(tag, date, isLoud = tag !in silent, wasShown = false) }
                summary.await(others.mapTo(mutableSetOf()) { it.first }, command.dones)
            }
        }
    }
}
