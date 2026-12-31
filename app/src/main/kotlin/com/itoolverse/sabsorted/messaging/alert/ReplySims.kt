package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SimAnswer

/** What is known, at the building of an alert, of the SIM a Reply would go with. */
sealed interface ReplySim {
    /** Not known yet: Reply opens the chat for now. */
    data object NotYet : ReplySim

    /** None is settled: Reply opens the chat. */
    data object OpenChat : ReplySim

    /**
     * [subId] is the SIM an answer from this alert is for. [slot] is what the button names it by, counting from 1
     * (see [simNumberOf]); null with one SIM, which needs no naming.
     */
    data class Direct(
        val subId: Int? = null,
        val slot: Int? = null,
    ) : ReplySim
}

/** What a person calls the SIM: 1 for the first place, which Android calls 0. */
fun simNumberOf(
    sims: List<Sim>?,
    subId: Int,
): Int? = sims?.firstOrNull { it.subId == subId }?.slot?.plus(1)

interface ReplySims {
    /** Never waits. */
    fun of(alert: NewAlert): ReplySim

    /** The alert of [tag] has no Reply button of this kind: a late answer changes nothing. */
    fun drop(tag: String)
}

private const val REMEMBERED = 100

// An answer can be quicker than the posting of the alert it is for, so it waits for the alert to be listed.
private const val LOOKS = 20
private const val LOOK_MS = 200L

// The alert of an unanswered question is not held for longer.
private const val GIVE_UP_MS = 60_000L

/**
 * Asks for a chat's SIM once for each alert and updates the alert when the answer is in. [ask] must return at
 * once and answer later, on any thread. [later] runs its work after [delayMs]. [update] is [NewestAlerts.again].
 */
class AskedReplySims(
    private val sims: () -> List<Sim>?,
    private val ask: (chatKey: String, answer: (SimAnswer) -> Unit) -> Unit,
    private val slotOf: (subId: Int) -> Int?,
    private val isShowing: (AlertKey) -> Boolean,
    private val update: (NewAlert) -> Unit,
    private val later: (delayMs: Long, work: () -> Unit) -> Unit,
) : ReplySims {
    /** [alert] is the newest built under the tag, or null once it has no use for the answer. */
    private class Question(
        var alert: NewAlert?,
    ) {
        var answer: ReplySim? = null

        /** Whether the building that asked has gone on without the answer. */
        var isLeft = false
    }

    private val questions =
        object : LinkedHashMap<String, Question>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Question>) = size > REMEMBERED
        }

    override fun of(alert: NewAlert): ReplySim {
        val chatKey = alert.chatKey
        if (chatKey == null) return ReplySim.OpenChat
        val only = sims()?.singleOrNull()
        // With SIMs that cannot be read it is asked: Reply then opens the chat unless the answer names one.
        return if (only == null) asked(alert, chatKey) else ReplySim.Direct(only.subId)
    }

    private fun asked(
        alert: NewAlert,
        chatKey: String,
    ): ReplySim {
        val tag = alert.key.tag
        val (question, isNew) =
            synchronized(questions) {
                val known = questions[tag]
                // Once delivered or given up, only a question still open has a use for an alert.
                if (known != null && (known.answer == null || known.alert != null)) known.alert = alert
                (known ?: Question(alert).also { questions[tag] = it }) to (known == null)
            }
        if (isNew) {
            val isAsked = runCatching { ask(chatKey) { answered(question, named(it)) } }.isSuccess
            if (!isAsked) synchronized(questions) { question.answer = ReplySim.OpenChat }
            if (synchronized(questions) { question.answer == null }) giveUpLater(tag, question)
        }
        return synchronized(questions) {
            // With the answer in, this building shows it: nothing older is to be posted over it.
            question.answer?.also { question.alert = null } ?: ReplySim.NotYet.also { question.isLeft = true }
        }
    }

    // Forgotten altogether, so that a later building asks again.
    private fun giveUpLater(
        tag: String,
        question: Question,
    ) {
        runCatching {
            later(GIVE_UP_MS) {
                synchronized(questions) {
                    if (question.answer == null) {
                        question.alert = null
                        questions.remove(tag, question)
                    }
                }
            }
        }
    }

    internal fun isHolding(tag: String): Boolean = synchronized(questions) { questions[tag]?.alert != null }

    override fun drop(tag: String) = synchronized(questions) { questions[tag]?.alert = null }

    // A SIM that cannot be named is not used unnamed.
    private fun named(answer: SimAnswer): ReplySim {
        val subId = (answer as? SimAnswer.Use)?.subId
        val slot = subId?.let { runCatching { slotOf(it) }.getOrNull() }
        return if (slot == null) ReplySim.OpenChat else ReplySim.Direct(subId, slot)
    }

    private fun answered(
        question: Question,
        answer: ReplySim,
    ) {
        val isLeft =
            synchronized(questions) {
                question.answer = answer
                // Any other answer leaves the button as it is, opening the chat.
                if (answer !is ReplySim.Direct) question.alert = null
                question.isLeft
            }
        if (isLeft) deliver(question, looks = 1)
    }

    // Nothing that fails here is anyone's to hear: the alert stays as it is, and its tap still opens the message.
    private fun deliver(
        question: Question,
        looks: Int,
    ) {
        val alert = synchronized(questions) { question.alert } ?: return
        runCatching {
            if (isShowing(alert.key)) {
                // Read again: the alert may have been built anew or dismissed since.
                synchronized(questions) { question.alert.also { question.alert = null } }?.let(update)
            } else if (looks < LOOKS) {
                later(LOOK_MS) { deliver(question, looks + 1) }
            } else {
                synchronized(questions) { question.alert = null }
            }
        }
    }
}
