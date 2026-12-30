// Callers and a person, made up, doing things in any order over the made-up phone: also in the middle of
// everything the poster does to it.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import kotlin.random.Random

private const val TURNS = 40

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
    private val counted = mutableListOf<NewAlert>()

    private val updating = mutableSetOf<String>()

    /** Tags a caller is posting just now. */
    private val posting = mutableSetOf<String>()

    private var next = 1L
    private var firstOfProcess = 1L

    /** New arrivals since the worker was last done, and whether it had then made room. */
    private var arrivals = 0
    private var hadRoom = true
    private var poster = phone.newPoster()
    private val person = MadeUpPerson(random, phone) { poster }

    init {
        android.delay = { slow[it] ?: 0 }
        android.drops = { it in lost }
        android.updatesPerSecond = if (seed % 3 == 0) 5 else null
        android.cancelLag = { if (random.nextInt(8) == 0) random.nextLong(20, 300) else 0 }
        android.changeDelay = { if (it == SUMMARY_TAG && random.nextInt(6) == 0) random.nextLong(100, 1_500) else 0 }
        phone.interrupt = { act(random.nextInt(ACTIONS)) }
        phone.deliver = person::deliver
    }

    private fun work() {
        if (!phone.work()) return
        arrivals = 0
        // What is cancelled and not yet gone still takes its place.
        hadRoom = android.taken <= limit - spare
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
        val tag = alert.key.tag
        // Another caller's post of it may be on its way to Android just now.
        val isInHand = !posting.add(tag)
        val isDue = !isInHand && isDueAtOnce(alert, isMissed)
        // One the summary counts may be posted all the same, and then takes a place too.
        if (!android.holds(tag)) arrivals++
        val switched = switches
        how(alert, book.done())
        if (!isInHand) posting.remove(tag)
        // A channel switched off and on again while it was posted drops it too.
        if (isDue && switched == switches && isStillDue(tag)) book.checkTaken(tag, arrivals)
    }

    // A missed alert for one the summary counts is only waited for: it is not posted again.
    private fun isDueAtOnce(
        alert: NewAlert,
        isMissed: Boolean,
    ): Boolean {
        val tag = alert.key.tag
        val isNew = !android.holds(tag) && !(isMissed && (book.isCounted(tag) || tag in book.banned))
        val isLoudCode = alert.channel == code(0).channel && alert.way == AlertWay.SOUND
        return isNew && isLoudCode && hadRoom && arrivals < spare && tag !in lost && isSwitchedOn()
    }

    private fun isSwitchedOn() = "codes" !in android.off && "permission" !in android.off

    // Others may have got in while it was posted. A header Android added unasked takes its place for real, and so
    // does one that was cancelled and is not yet gone.
    private fun isStillDue(tag: String): Boolean {
        val isTaken = (phone.isHeaderUnseen || android.taken > android.size) && android.taken >= limit
        return arrivals <= spare && tag !in book.gone && tag !in book.banned && isSwitchedOn() && !isTaken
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
        val tag = alert.key.tag
        // Heard, then taken down to make room with no summary to count it, so never noted: told anew, it may
        // sound again.
        if (book.everSummaryOff && tag in android.cancels) book.allowedSounds.merge(tag, 1, Int::plus)
        book.log("missed $tag")
        arrive(alert.again(isReceived = false), poster::postMissed, isMissed = true)
    }

    // Also one counted before, and one twice in the same call.
    private fun count() {
        val new = List(random.nextInt(1, 4)) { message(isCode = false) }
        val old = counted.filter { it.key.tag !in book.gone }.randomOrNull(random)
        val all = new + listOfNotNull(old.takeIf { random.nextInt(3) == 0 }, new[0].takeIf { random.nextInt(8) == 0 })
        counted.addAll(new)
        book.log("count ${all.map { it.key.tag }}")
        poster.count(all.map { it.key to it.listDateMs }, book.done())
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
        val tag = alert.key.tag
        book.log("update $tag")
        val isOuter = updating.add(tag)
        poster.update(alert.again(isCode = alert.channel == code(0).channel || tag in upgraded))
        if (isOuter) updating.remove(tag)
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
        // An update with the content from before may land after it, and the code is then shown, and sounds, anew.
        if (tag in updating) book.allowedSounds.merge(tag, 1, Int::plus)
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

    private var switches = 0

    private fun switch() {
        switches++
        val channel = listOf("codes", "other", "summary", "permission").random(random)
        if (!android.off.remove(channel)) {
            book.observe()
            val taken = android.switchOff(channel)
            book.banned.addAll(taken)
            // Taken down before it was noted, the poster cannot tell it from a lost one: once more.
            // A code found late has yet to be noted as one, whatever the note says.
            book.toggled.addAll(
                taken.filter { tag -> book.messages[tag]?.let { !marks.isSeen(it.key) } == true || tag in upgraded },
            )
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
            13 -> person.takeAway("swipe")
            14 -> person.swipeGroup()
            15 -> person.takeAway("tap")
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
        // The first call of a process may as well be a count.
        if (random.nextBoolean()) count()
        val again = unseen()
        again.forEach { book.allowedSounds.merge(it.key.tag, 1, Int::plus) }
        // Not one that was removed or taken away while the others were told.
        again.forEach {
            if (it.key.tag !in book.gone) arrive(it.again(isReceived = false), poster::postMissed, isMissed = true)
        }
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
        // The word of a tap made while all this settled.
        while (person.isHeardFromStill) {
            phone.advance(INTENT_MS)
            person.deliver()
            work()
        }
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
