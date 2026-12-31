package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.settings.NewChatSim
import com.itoolverse.sabsorted.data.user.ChatSimRow
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private const val STEP = "chat-sim"

/**
 * The SIM of a chat. A SIM that was chosen and is not in the phone is answered with [SimAnswer.Gone]: no other
 * takes its place. While the SIMs, the chat's choice or the setting cannot be read, the answer is
 * [SimAnswer.Ask], so that nothing goes by a guess.
 */
class SimChoice internal constructor(
    private val records: SendRecords,
    private val port: SmsPort,
    private val choices: suspend () -> SendChoices,
    private val io: CoroutineDispatcher,
) {
    private class Kept(
        val row: ChatSimRow?,
    )

    suspend fun forChat(chatKey: String): SimAnswer =
        withContext(io) {
            Step.running(STEP) {
                val sims = port.sims()
                val kept = records.read { Kept(it.chatSim(chatKey)) }
                when {
                    sims == null || kept == null -> SimAnswer.Ask
                    kept.row != null -> chosen(kept.row, sims)
                    else -> forNewChat(sims)
                }
            }
        }

    /** The person chose [subId] in this chat. False when it is not in the phone, or could not be saved. */
    suspend fun remember(
        chatKey: String,
        subId: Int,
    ): Boolean =
        withContext(io) {
            Step.running(STEP) {
                val sim = port.sims()?.firstOrNull { it.subId == subId }
                sim != null && records.change { it.putChatSim(ChatSimRow(chatKey, sim.slot, subId)) } != null
            }
        }

    /*
     * Android gives a card the same id each time it is put in, and a new card a new one. The ids start again only
     * when its own list of SIMs is made anew; the slot then has to agree as well.
     */
    private fun chosen(
        row: ChatSimRow,
        sims: List<Sim>,
    ) = use(sims.firstOrNull { it.subId == row.simSubId && it.slot == row.simSlot })

    private suspend fun forNewChat(sims: List<Sim>): SimAnswer {
        val only = sims.singleOrNull()
        return when (orNull { choices() }?.newChatSim) {
            null -> {
                SimAnswer.Ask
            }

            NewChatSim.SIM_1 -> {
                use(sims.firstOrNull { it.slot == 0 })
            }

            NewChatSim.SIM_2 -> {
                use(sims.firstOrNull { it.slot == 1 })
            }

            NewChatSim.ASK -> {
                only?.let { use(it) } ?: SimAnswer.Ask
            }

            NewChatSim.PHONE_DEFAULT -> {
                val phones = port.defaultSmsSim()
                (sims.firstOrNull { it.subId == phones } ?: only)?.let { use(it) } ?: SimAnswer.Ask
            }
        }
    }

    private fun use(sim: Sim?) = if (sim == null) SimAnswer.Gone else SimAnswer.Use(sim.subId)
}
