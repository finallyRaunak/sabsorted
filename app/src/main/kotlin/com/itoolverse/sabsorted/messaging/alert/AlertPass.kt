// What a look at the list says of everything handed to Android and not yet seen there. The worker's.

package com.itoolverse.sabsorted.messaging.alert

private const val LATE_MS = 10_000L

/**
 * How long after its post an alert that a look does not show is taken to be lost, so that the word of a swipe or
 * a tap arrives first. The worker's own slow work never begins this anew.
 */
private const val RETRY_MS = 500L
private const val POSTS = 3

/** A code Android lost this often, with a place seemingly free, is taken to find the phone full. */
private const val BLIND_POSTS = 2

/** How many give way for one code on the word of no number: past that it is something else. */
private const val BLIND_ROOM = 2

@Suppress("TooManyFunctions") // One small step each, over one alert.
internal class AlertPass(
    private val desk: Desk,
    private val summary: SummaryCount,
    private val room: AlertRoom,
) {
    private val clock = desk.clock

    /** Until then an alert that was given up may still be listed. */
    var watchUntil = 0L
        private set

    fun run() {
        desk.waiting.values.forEach { it.blindSince = null }
        newestFirst().forEach(::look)
        desk.late.filter { desk.listed(it) != null }.forEach {
            desk.late.remove(it)
            if (!summary.isCounted(it)) desk.notes.owe(it, Rank(desk.received[it], 0))
        }
        takeOutShowing()
        if (clock.now() >= watchUntil) desk.late.clear()
    }

    /** Without the list nothing can be confirmed; what has waited too long for one is given up. */
    fun runBlind() {
        desk.waiting.values.filter(::isBlindTooLong).forEach {
            desk.finish(it.dones, AlertEnd.NOT_SHOWING)
            desk.waiting.remove(it.tag)
        }
    }

    private fun isBlindTooLong(item: Item): Boolean {
        val since = item.blindSince ?: clock.now().also { item.blindSince = it }
        return clock.now() - since >= RETRY_MS * POSTS
    }

    /**
     * The codes and last copies that are not on the screen as they should be: newly posted, or lost. While there
     * is one, nothing is done but what gets it there. The newest first.
     */
    fun urgent(): List<Item> =
        newestFirst().filter { isUrgentKind(it) && !it.isUpdate && !desk.board.isTouched(it.tag) && isMissing(it) }

    private fun isUrgentKind(item: Item) = item.kind == Kind.CODE || item.kind == Kind.LAST_COPY

    private fun isMissing(item: Item): Boolean {
        val listed = desk.listed(item.tag)
        return listed == null || (item.soundsAgain && !listed.isCode)
    }

    /** One step towards getting [urgent] there. False when only time can help. */
    fun hurry(urgent: List<Item>): Boolean =
        room.cancelPressing() ||
            // One post more costs no note, so it comes before anything gives way.
            urgent.firstOrNull { isDue(it) && (it.isGone || it.posts < BLIND_POSTS) }?.let(::post) != null ||
            urgent.firstOrNull(::wantsRoom)?.let(::makeRoomFor) == true ||
            urgent.firstOrNull(::isDue)?.let(::post) != null

    /** Posts one again that is due, when nothing is urgent. */
    fun repost(): Boolean {
        val item =
            newestFirst().firstOrNull { isDue(it) && !desk.board.isTouched(it.tag) }
                ?: return false
        post(item)
        return true
    }

    private fun post(item: Item) {
        val listed = desk.listed(item.tag)
        // In place of one that shows as no code, a code found late has still to sound. Over any other that is
        // listed, only the content changes: without a noise, as it may be swiped away between look and post.
        val isLateCode = listed?.isCode == false && item.posting.isCode && item.soundsAgain
        val posting =
            if (item.isQuiet || (listed != null && !isLateCode)) {
                item.posting.quiet()
            } else {
                item.posting.repost(again = isLateCode)
            }
        item.posts++
        item.postedAt = clock.now()
        desk.post(posting)
        // A caller handed over a newer one meanwhile, which this may have covered.
        if ((desk.board.heard(item.tag) ?: 0) > posting.heard) desk.overtaken.add(item.tag)
    }

    private fun newestFirst() = desk.waiting.values.sortedByDescending { it.rank }

    private fun isLost(item: Item) = clock.now() - item.postedAt >= RETRY_MS

    // Android has a place for it, by this step's look and what callers are handing over now. A code or a last
    // copy may take any place; another leaves those kept free, and one for each that is on its way.
    private fun hasPlace(item: Item): Boolean {
        val coming =
            if (isUrgentKind(item)) {
                0
            } else {
                desk.waiting.values.count {
                    it !== item && !it.isUpdate && !it.isGone && desk.listed(it.tag) == null
                }
            }
        val taken = desk.view.size + coming + desk.board.inHandBeside(desk.view.map { it.tag }, item.tag)
        return taken < (if (isUrgentKind(item)) desk.limit else room.most)
    }

    private fun isDue(item: Item): Boolean {
        if (desk.board.isUnwanted(item.tag)) return false
        return when {
            // Listed with old content: not posted by anyone yet, or the change was shed.
            desk.listed(item.tag) != null -> item.posts < POSTS && (item.posts == 0 || isLost(item))

            else -> isLost(item) && hasPlace(item) && (item.isGone || item.posts < POSTS)
        }
    }

    // Lost, and no place for it: known by the number, or because it was lost again where one seemed free.
    private fun wantsRoom(item: Item): Boolean {
        if (desk.listed(item.tag) != null || !isLost(item)) return false
        val isBlind = !item.isGone && item.posts >= BLIND_POSTS && item.gaveWayBlind < BLIND_ROOM
        val isFull = !hasPlace(item)
        return (isFull || isBlind) && room.canMakeRoomFor(item, isBlind = !isFull)
    }

    private fun makeRoomFor(item: Item): Boolean {
        val isBlind = hasPlace(item)
        // A step by itself: nothing has given way yet.
        if (isBlind && room.askMark(item)) return true
        if (isBlind) item.gaveWayBlind++
        // Full, as was known or has now proved: once there is room, it starts again as one just posted.
        item.posts = 0
        // Android has not got it, and it goes there as soon as the place is free.
        item.postedAt = GONE
        return room.makeRoomFor(item, isBlind)
    }

    private fun look(item: Item) {
        // What a caller is at, or has taken down, is left to what the caller leaves for the worker.
        if (desk.board.isTouched(item.tag) || desk.board.isUnwanted(item.tag)) return
        val listed = desk.listed(item.tag)
        // Seen on the screen, it has been heard: should it go before its new content shows, the person took it.
        if (listed != null && listed.heard >= item.posting.heard && !isMissing(item)) item.isQuiet = true
        when {
            listed != null && listed.stamp >= item.posting.stamp -> {
                arrived(item)
            }

            listed == null && isLeftAlone(item) -> {
                desk.waiting.remove(item.tag)
            }

            // Switched off since it was posted: Android took it down, and would drop it again.
            listed == null && !desk.allowed(item.posting) -> {
                desk.waiting.remove(item.tag)
                desk.finish(item.dones, AlertEnd.NOT_ALLOWED)
            }

            isSpent(item, listed) -> {
                giveUp(item, listed)
            }
        }
    }

    // New content for one that is gone. One just taken down as it was updated may still be on its way back.
    private fun isLeftAlone(item: Item) = item.isUpdate && (!item.wasTakenDown || isLost(item))

    // Posted as often as it may be, or with no place to be had and nothing that can make one.
    private fun isSpent(
        item: Item,
        listed: Shown?,
    ): Boolean =
        isLost(item) &&
            when {
                listed != null -> item.posts >= POSTS
                isUrgentKind(item) -> !isDue(item) && !wantsRoom(item) && !room.isFreeing()
                else -> item.posts >= POSTS || (!hasPlace(item) && !room.canMakeRoom(item))
            }

    private fun arrived(item: Item) {
        desk.waiting.remove(item.tag)
        if (item.isUpdate && !item.wasTakenDown) return
        desk.notes.owe(item.tag, item.rank, item.dones) { summary.settled(item.tag, AlertEnd.SHOWING) }
    }

    private fun giveUp(
        item: Item,
        listed: Shown?,
    ) {
        desk.waiting.remove(item.tag)
        if (listed != null) {
            // Only a change to it was shed. A code found late that never showed as one has not sounded as one.
            val end = if (item.soundsAgain && !listed.isCode) AlertEnd.NOT_SHOWING else AlertEnd.SHOWING
            if (!item.isUpdate) desk.notes.owe(item.tag, item.rank, item.dones, end)
            return
        }
        desk.late.add(item.tag)
        if (!item.isGone) watchUntil = clock.now() + LATE_MS
        // One noted before was alerted once, and may have been taken away by the person: it is not counted.
        val isCounted = isMessage(item.tag) && desk.isSummaryAllowed && !desk.notes.isWritten(item.tag)
        if (isCounted) {
            summary.add(item.tag, item.posting.listDateMs, isLoud = item.posting.isHeardByItself, wasShown = false)
            summary.await(setOf(item.tag), item.dones)
        } else {
            desk.finish(item.dones, AlertEnd.NOT_SHOWING)
        }
    }

    // An alert that Android listed late is not counted: it is showing.
    private fun takeOutShowing() {
        summary.tags
            .filter { it !in desk.waiting && it !in desk.leaving && !desk.board.isTouched(it) }
            .forEach { tag ->
                val listed = desk.listed(tag) ?: return@forEach
                summary.drop(tag)
                desk.notes.owe(tag, desk.rank(listed)) { summary.settled(tag, AlertEnd.SHOWING) }
            }
    }
}
