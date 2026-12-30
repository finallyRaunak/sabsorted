// What the callers left, taken into the worker's state. Nothing here touches the phone.

package com.itoolverse.sabsorted.messaging.alert

internal class Intake(
    private val desk: Desk,
    private val summary: SummaryCount,
) {
    fun takeIn() = desk.board.drain().forEach(::take)

    private fun take(command: Command) {
        val tag = command.tag.orEmpty()
        when (command) {
            is Command.Posted -> posted(command.item)
            is Command.Updated -> updated(command)
            is Command.Removed -> removed(tag)
            is Command.Dismissed -> dismissed(tag)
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
            item.isDropped = item.isDropped && old.isDropped
        }
        if (desk.overtaken.remove(item.tag)) item.soundsAgain = false
        item.isCancelled = desk.crossed.remove(item.tag) && !item.isDropped
        item.isQuiet = item.isCancelled
        item.postedAt = desk.clock.now()
        if (desk.forsake(item)) return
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

    private fun updated(command: Command.Updated) {
        val posting = command.posting
        if (posting.tag in desk.leaving) return
        val old = desk.waiting[posting.tag]
        if (desk.board.isUnwanted(posting.tag)) {
            if (old == null || !desk.forsake(old)) desk.cancel(posting.tag)
            return
        }
        val item =
            old ?: Item(posting, command.kind, Rank(desk.received[posting.tag], posting.listDateMs)).also {
                it.isUpdate = true
                desk.waiting[posting.tag] = it
            }
        item.posting = posting
        // Left to the worker to post, over what is listed: at once.
        val isDueNow = !command.isHanded && desk.listed(posting.tag) != null
        item.posts = if (isDueNow) 0 else 1
        item.postedAt = if (isDueNow) 0 else desk.clock.now()
    }

    private fun removed(tag: String) {
        desk.waiting.remove(tag)?.let { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        desk.finish(desk.notes.drop(tag), AlertEnd.SHOWING)
        desk.leaving.remove(tag)
        desk.late.remove(tag)
        summary.remove(tag, AlertEnd.NOT_SHOWING)
        desk.cancelled.add(tag)
    }

    private fun dismissed(tag: String) {
        if (tag == SUMMARY_TAG) {
            summary.dismissed()
            return
        }
        val item = desk.waiting.remove(tag)
        desk.leaving.remove(tag)
        desk.late.remove(tag)
        summary.remove(tag, AlertEnd.SHOWING)
        desk.notes.owe(tag, item?.rank ?: rankNow(), item?.dones.orEmpty())
        desk.view.removeAll { it.tag == tag }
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
                others.forEach { (tag, date) -> summary.add(tag, date, isLoud = true, wasShown = false) }
                summary.await(others.mapTo(mutableSetOf()) { it.first }, command.dones)
            }
        }
    }
}
