// What the app's callers do in a made-up world: the messages they make up, and every call on the poster.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import kotlin.random.Random

class WorldCalls(
    private val random: Random,
    private val phone: MeddledPhone,
    private val person: () -> MadeUpPerson,
    private val poster: () -> CheckedPoster,
) {
    private val android = phone.android
    private val marks = phone.marks
    private val book = phone.book

    /** Without lost listings, failing notes and channels switched off the order of the codes is exact. */
    var isCalm = false

    val lost = mutableSetOf<String>()
    val slow = mutableMapOf<String, Long>()
    private val upgraded = mutableSetOf<String>()
    private val counted = mutableListOf<NewAlert>()

    /** Tags a caller is posting just now. */
    private val posting = mutableSetOf<String>()

    private var next = 1L
    private var firstOfProcess = 1L

    /** New arrivals since the worker was last done, and whether it had then made room. */
    var arrivals = 0
    var hadRoom = true
    var spare = 0

    private var switches = 0

    fun message(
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

    private val NewAlert.isCode get() = channel == code(0).channel

    private fun NewAlert.again(
        isCode: Boolean = this.isCode,
        isReceived: Boolean = true,
    ): NewAlert =
        alert(
            listDateMs,
            isCode = isCode,
            date = listDateMs,
            received = receivedElapsedMs.takeIf { isReceived },
            way = way,
            chat = chatKey,
            key = key,
        )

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
        // One the poster took down to make room is counted, also before the file says so.
        val isCounted = book.isCounted(tag) || tag in book.banned || tag in android.cancels
        val isNew = !android.holds(tag) && !(isMissed && isCounted)
        val isLoudCode = alert.isCode && alert.way == AlertWay.SOUND
        val isToBeLost = tag in lost || phone.isToBeLost(tag) || (isMissed && phone.hasBeenLost(tag))
        return isNew && isLoudCode && hadRoom && arrivals < spare && !isToBeLost && isSwitchedOn()
    }

    private fun isSwitchedOn() = "codes" !in android.off && "permission" !in android.off

    // Others may have got in while it was posted. A header Android added unasked takes its place for real, and so
    // does one that was cancelled and is not yet gone, or a phone that keeps fewer than it says.
    private fun isStillDue(tag: String): Boolean {
        val isUncounted = phone.isHeaderUnseen || android.taken > android.size || android.limit < phone.limit
        val isTaken = isUncounted && (android.taken >= android.limit || tag in android.droppedFull)
        return arrivals <= spare && tag !in book.gone && tag !in book.banned && isSwitchedOn() && !isTaken
    }

    fun postNew() {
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
        // Lost once, for no reason the poster can know: it has to make that good.
        if (!isCalm && random.nextInt(10) == 0) phone.loseOnce(tag)
        book.log("post $tag ${alert.channel} $way")
        arrive(alert, poster()::post)
    }

    private fun unseen() = book.messages.values.filter { !marks.holds(it.key) && it.key.tag !in book.gone }

    private fun postMissed() {
        val alert = unseen().randomOrNull(random) ?: return
        val tag = alert.key.tag
        // Heard, then taken down to make room with no summary to count it, so never noted: told anew, it may
        // sound again.
        if (tag in book.cancelledWithoutSummary) book.allowedSounds.merge(tag, 1, Int::plus)
        book.log("missed $tag")
        arrive(alert.again(isReceived = false), poster()::postMissed, isMissed = true)
    }

    // Also one counted before, and one twice in the same call.
    private fun count() {
        val new = List(random.nextInt(1, 4)) { message(isCode = false) }
        val old = counted.filter { it.key.tag !in book.gone }.randomOrNull(random)
        val all = new + listOfNotNull(old.takeIf { random.nextInt(3) == 0 }, new[0].takeIf { random.nextInt(8) == 0 })
        counted.addAll(new)
        book.log("count ${all.map { it.key.tag }}")
        poster().count(all.map { it.key to it.listDateMs }, book.done())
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
        poster().replace(old.key, row, book.done())
    }

    // Sometimes with a code found in it, before anyone posts it as one: an update makes no sound for that.
    private fun update() {
        val alert =
            book.messages.values
                .filter { it.way != AlertWay.HOLD_BACK }
                .randomOrNull(random) ?: return
        val tag = alert.key.tag
        val isCode = alert.isCode || tag in upgraded || random.nextInt(3) == 0
        book.log("update $tag code=$isCode")
        poster().update(alert.again(isCode = isCode))
    }

    // Also in one the person has just swiped, whose word is still on its way.
    private fun upgrade() {
        val alert =
            book.messages.values
                .filter { !it.isCode && it.way != AlertWay.HOLD_BACK }
                .filter { isOpenToACode(it.key.tag) }
                .randomOrNull(random) ?: return
        val tag = alert.key.tag
        // Only a message of this process has a time of receipt.
        val received = alert.listDateMs.takeIf { it >= firstOfProcess }
        val asCode = alert(alert.listDateMs, true, alert.listDateMs, received, key = alert.key)
        upgraded.add(tag)
        if (tag in book.dismissed) book.foundSinceSwiped.add(tag)
        if (alert.way == AlertWay.SILENT) book.silentFirst.add(tag)
        book.messages[tag] = asCode
        book.allowedSounds.merge(tag, 1, Int::plus)
        book.log("code found in $tag")
        // One the person has swiped comes back to be heard, and takes a place again.
        if (!android.holds(tag)) arrivals++
        poster().post(asCode, book.done())
    }

    private fun isOpenToACode(tag: String): Boolean {
        if (tag in upgraded || tag in book.closed) return false
        return person().isStillHeardFrom(tag) || (tag !in book.gone && android.holds(tag))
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
        poster().remove(book.messages.getValue(tag).key)
    }

    fun switch() {
        switches++
        val channel = listOf("codes", "other", "summary", "permission").random(random)
        if (!android.off.remove(channel)) {
            book.observe()
            val taken = android.switchOff(channel)
            taken.forEach(book::summaryGone)
            book.banned.addAll(taken)
            // Taken down before it was noted, the poster cannot tell it from a lost one: once more.
            // A code found late has yet to be noted as one, whatever the note says.
            book.toggled.addAll(
                taken.filter { tag -> book.messages[tag]?.let { !marks.holds(it.key) } == true || tag in upgraded },
            )
        }
        if ("summary" in android.off || "permission" in android.off) book.everBannedSummary = true
        book.log("off ${android.off}")
    }

    fun problem() {
        arrivals++
        poster().problem(AlertKey.Problem(ProblemKind.UNSENT, next++), null)
    }

    fun call(action: Int) {
        when (action) {
            0 -> postMissed()
            1 -> count()
            2 -> replace()
            3 -> update()
            4 -> upgrade()
            else -> remove()
        }
    }

    fun newProcess() {
        firstOfProcess = next
        book.log("NEW PROCESS")
        // The first call of a process may as well be a count.
        if (random.nextBoolean()) count()
        val again = unseen()
        again.forEach { book.allowedSounds.merge(it.key.tag, 1, Int::plus) }
        // Not one that was removed or taken away while the others were told.
        again.forEach {
            if (it.key.tag !in book.gone) arrive(it.again(isReceived = false), poster()::postMissed, isMissed = true)
        }
    }

    /** An id no message has, for a call that is about nothing. */
    fun unused() = rowKey(next++)
}
