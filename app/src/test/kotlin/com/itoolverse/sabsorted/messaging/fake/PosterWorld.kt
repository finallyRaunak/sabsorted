// Callers and a person, made up, doing things in any order over the made-up phone: also in the middle of
// everything the poster does to it.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.HEADER_PREFIX
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import kotlin.random.Random

private const val TURNS = 40

/** Within this the word of a swipe or a tap arrives: less than the poster waits before it posts again. */
private const val INTENT_MS = 400L

/** While it waits for a post to be listed, the poster looks at least this often. */
private const val LOOK_MS = 500L

class PosterWorld(
    val seed: Int,
) {
    private val random = Random(seed)

    /** Without lost listings, failing notes and channels switched off the order of the codes is exact. */
    private val isCalm = seed % 2 == 0
    private val limit = if (seed % 4 < 2) 10 else 15
    private val spare = limit / 5
    private val phone = MeddledPhone(random, seed, limit)
    private val android = phone.android
    private val clock = phone.clock
    private val marks = phone.marks
    private val book = phone.book
    val faults: List<String> get() = book.faults

    private val lost = mutableSetOf<String>()
    private val slow = mutableMapOf<String, Long>()
    private val upgraded = mutableSetOf<String>()

    /** Swipes and taps whose word is still on its way: when, and what. */
    private val intents = mutableListOf<Pair<Long, String>>()
    private var next = 1L
    private var firstOfProcess = 1L

    /** New arrivals since the worker was last done, and whether it had then made room. */
    private var arrivals = 0
    private var hadRoom = true
    private var poster = phone.newPoster()

    init {
        android.delay = { slow[it] ?: 0 }
        android.drops = { it in lost }
        android.updatesPerSecond = if (seed % 3 == 0) 5 else null
        phone.interrupt = { act(random.nextInt(ACTIONS)) }
        phone.deliver = ::deliver
    }

    private fun work() {
        if (!phone.work()) return
        arrivals = 0
        // A header Android added since the poster's last call has no place made for it yet.
        hadRoom = !phone.isHeaderUnseen && android.size <= limit - spare
    }

    private fun message(
        isCode: Boolean,
        way: AlertWay = AlertWay.SOUND,
        isHeld: Boolean = false,
    ): NewAlert {
        val id = next++
        val chat = if (!isCode && random.nextInt(3) == 0) "-${random.nextInt(3)}" else null
        val key = if (isHeld) AlertKey.Held("made-up$id") else rowKey(id)
        val alert = alert(id, isCode = isCode, date = id, received = id, way = way, chat = chat, key = key)
        book.messages[key.tag] = alert
        book.allowedSounds[key.tag] = 1
        return alert
    }

    private fun NewAlert.again(
        isCode: Boolean = channel == code(0).channel,
        isReceived: Boolean = true,
    ): NewAlert {
        val id = listDateMs
        return alert(
            id,
            isCode = isCode,
            date = id,
            received = receivedElapsedMs.takeIf { isReceived },
            way = way,
            chat = chatKey,
            key = key,
        )
    }

    // Law 7: with places kept free, Android has a new code as soon as post returns.
    private fun arrive(
        alert: NewAlert,
        how: (NewAlert, (AlertEnd) -> Unit) -> Unit,
        isMissed: Boolean = false,
    ) {
        // A missed alert for one the summary counts is only waited for: it is not posted again.
        val isNew = !android.holds(alert.key.tag) && !(isMissed && book.isCounted(alert.key.tag))
        val tag = alert.key.tag
        val isDue =
            isNew && !(isMissed && tag in book.banned) && hadRoom && arrivals < spare &&
                alert.channel == code(0).channel && tag !in lost &&
                "codes" !in android.off && "permission" !in android.off && alert.way == AlertWay.SOUND
        if (isNew) arrivals++
        how(alert, book.done())
        if (isDue) book.checkTaken(tag, arrivals)
    }

    private fun postNew() {
        val way =
            when (random.nextInt(14)) {
                0 -> AlertWay.HOLD_BACK
                1 -> AlertWay.SILENT
                else -> AlertWay.SOUND
            }
        val isCode = way == AlertWay.SOUND && random.nextBoolean()
        val alert = message(isCode, way, isHeld = random.nextInt(12) == 0)
        val tag = alert.key.tag
        if (way == AlertWay.HOLD_BACK) {
            book.heldBack.add(tag)
            book.gone.add(tag)
        }
        if (random.nextInt(5) == 0) slow[tag] = random.nextLong(100, 4_000)
        if (!isCalm && random.nextInt(10) == 0) {
            lost.add(tag)
            book.gone.add(tag)
        }
        book.log("post $tag ${alert.channel} $way")
        arrive(alert, poster::post)
    }

    private fun unseen() = book.messages.values.filter { !marks.isSeen(it.key) && it.key.tag !in book.gone }

    private fun postMissed() {
        val alert = unseen().randomOrNull(random) ?: return
        book.log("missed ${alert.key.tag}")
        arrive(alert.again(isReceived = false), poster::postMissed, isMissed = true)
    }

    private fun count() {
        val new = List(random.nextInt(1, 4)) { message(isCode = false) }
        book.log("count ${new.map { it.key.tag }}")
        poster.count(new.map { it.key to it.listDateMs }, book.done())
    }

    private fun replace() {
        val old =
            book.messages.values.filter { it.key is AlertKey.Held && it.key.tag !in book.gone }.randomOrNull(
                random,
            )
        if (old == null) return
        val row = message(isCode = false)
        book.log("replace ${old.key.tag} ${row.key.tag}")
        book.gone.add(old.key.tag)
        arrivals++
        poster.replace(old.key, row, book.done())
    }

    private fun update() {
        val alert =
            book.messages.values
                .filter { it.way != AlertWay.HOLD_BACK }
                .randomOrNull(random) ?: return
        book.log("update ${alert.key.tag}")
        poster.update(alert.again(isCode = alert.channel == code(0).channel || alert.key.tag in upgraded))
    }

    private fun upgrade() {
        val alert =
            book.messages.values
                .filter { it.channel != code(0).channel && it.way != AlertWay.HOLD_BACK }
                .filter { it.key.tag !in book.gone && it.key.tag !in upgraded && android.holds(it.key.tag) }
                .randomOrNull(random) ?: return
        val tag = alert.key.tag
        // Only a message of this process has a time of receipt.
        val received = alert.listDateMs.takeIf { it >= firstOfProcess }
        val asCode = alert(alert.listDateMs, true, alert.listDateMs, received, key = alert.key)
        upgraded.add(tag)
        if (alert.way == AlertWay.SILENT) book.silentFirst.add(tag)
        book.messages[tag] = asCode
        book.allowedSounds.merge(tag, 1, Int::plus)
        book.log("code found in $tag")
        poster.post(asCode, book.done())
    }

    private fun remove() {
        val tag =
            book.messages.keys
                .filter { it !in book.gone }
                .randomOrNull(random) ?: return
        book.log("remove $tag")
        book.gone.add(tag)
        book.closed.add(tag)
        book.takeDown(tag)
        poster.remove(book.messages.getValue(tag).key)
    }

    private fun listedTags() = android.list().mapNotNull { it.tag }.filter { !it.startsWith(HEADER_PREFIX) }

    /**
     * A swipe, or a tap on the alert itself. Android takes it off the screen at once; its word comes a little
     * later.
     */
    private fun takeAway(how: String) {
        book.observe()
        val tag = listedTags().randomOrNull(random) ?: return
        val stood = if (tag == SUMMARY_TAG) book.stoodFor() else setOf(tag)
        book.dismissed.addAll(stood)
        book.gone.addAll(stood)
        book.messages[tag]?.let { alert ->
            // Gone before any look could see it, so the poster may take it for lost and post it once more.
            val isUnseen = tag !in phone.looked && (android.listedFor(tag) ?: LOOK_MS) < LOOK_MS
            if (isUnseen) {
                book.allowedSounds.merge(tag, 1, Int::plus)
            } else if (marks.isSeen(alert.key)) {
                book.closed.add(tag)
            }
        }
        android.dismiss(tag)
        book.log("$how $tag $stood")
        intents.add(clock.now() + random.nextLong(0, INTENT_MS) to tag)
    }

    private fun deliver() {
        while (true) {
            val due = intents.firstOrNull { it.first <= clock.now() } ?: return
            intents.remove(due)
            // A summary posted since may have told more; this word settles that too.
            if (due.second == SUMMARY_TAG) {
                book.dismissed.addAll(book.inListedSummary)
                book.gone.addAll(book.inListedSummary)
            }
            book.log("word of ${due.second}")
            book.takeDown(due.second)
            poster.dismissed(due.second)
        }
    }

    private fun switch() {
        val channel = listOf("codes", "other", "summary", "permission").random(random)
        if (!android.off.remove(channel)) {
            book.observe()
            val taken = android.switchOff(channel)
            book.banned.addAll(taken)
            // Taken down before it was noted, the poster cannot tell it from a lost one: once more.
            taken
                .filter { tag -> book.messages[tag]?.let { !marks.isSeen(it.key) } == true }
                .forEach { book.allowedSounds.merge(it, 1, Int::plus) }
        }
        if ("summary" in android.off || "permission" in android.off) book.everSummaryOff = true
        book.log("off ${android.off}")
    }

    private fun act(action: Int) {
        if (action in POSTS) postNew() else other(action)
    }

    private fun other(action: Int) {
        when (action) {
            in APP_CALLS -> call(action)
            13, 14 -> takeAway("swipe")
            15 -> takeAway("tap")
            16 -> if (!isCalm) switch()
            17 -> if (!isCalm) phone.isFailing = !phone.isFailing
            18 -> problem()
            else -> androidsHeader()
        }
    }

    private fun call(action: Int) {
        when (action) {
            7 -> postMissed()
            8 -> count()
            9 -> replace()
            10 -> update()
            11 -> upgrade()
            else -> remove()
        }
    }

    private fun problem() {
        arrivals++
        poster.problem(AlertKey.Problem(ProblemKind.UNSENT, next++), null)
    }

    private fun androidsHeader() {
        arrivals++
        android.addAndroidHeader()
        phone.isHeaderUnseen = true
    }

    private fun newProcess() {
        work()
        phone.advance(10_000)
        work()
        poster = phone.newPoster()
        firstOfProcess = next
        book.log("NEW PROCESS")
        val again = unseen()
        again.forEach { book.allowedSounds.merge(it.key.tag, 1, Int::plus) }
        again.forEach { arrive(it.again(isReceived = false), poster::postMissed, isMissed = true) }
    }

    fun play() {
        repeat(TURNS) {
            when (val action = random.nextInt(ACTIONS + 4)) {
                ACTIONS -> newProcess()
                in ACTIONS + 1..ACTIONS + 3 -> phone.advance(random.nextLong(100, 1_000))
                else -> act(action)
            }
            if (random.nextInt(3) != 0) work()
        }
        settle()
        book.check(Quiet(isCalm, limit, spare))
    }

    // Everything healthy again, and one more arrival to set the work going.
    private fun settle() {
        phone.isFailing = false
        android.off.clear()
        work()
        phone.advance(5_000)
        val last = message(isCode = false)
        book.log("last ${last.key.tag}")
        arrivals++
        poster.post(last, book.done())
        repeat(2) {
            work()
            phone.advance(20_000)
        }
        work()
        oneMoreEvent()
    }

    // A header Android added after the poster's last call: the next event, of any kind, has to put it right.
    private fun oneMoreEvent() {
        if (!phone.isHeaderUnseen) return
        book.log("one more event")
        poster.remove(rowKey(next++))
        work()
        phone.advance(20_000)
        work()
    }

    private companion object {
        const val ACTIONS = 20
        val POSTS = 0..6
        val APP_CALLS = 7..12
    }
}
