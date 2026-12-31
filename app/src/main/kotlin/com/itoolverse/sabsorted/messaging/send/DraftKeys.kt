package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.NumberFormatter

/** The chat that a draft to [address] belongs to. Null when that cannot be told now. */
interface DraftKeys {
    suspend fun chatKey(
        address: String,
        subId: Int?,
    ): String?

    /** The keys that today's rules give a chat with [recipients], one for each country a SIM may stand for. */
    suspend fun chatKeys(recipients: List<String>): Set<String>
}

/** Made by the same function that keys a stored message, so that one chat is never two. */
class NumberDraftKeys(
    private val formatter: NumberFormatter,
    private val simCountries: suspend () -> Map<Int, String>,
    private val ownNumbers: suspend () -> OwnNumbers,
) : DraftKeys {
    override suspend fun chatKey(
        address: String,
        subId: Int?,
    ): String = keyOf(listOf(address), subId?.let { simCountries()[it] }, OwnNumbers())

    override suspend fun chatKeys(recipients: List<String>): Set<String> {
        val own = ownNumbers()
        // With the country of no SIM known, a number without one is read as for a message with no known SIM.
        val countries: Collection<String?> = simCountries().values.ifEmpty { listOf(null) }
        return countries.map { keyOf(recipients, it, own) }.toSet()
    }

    // Several people make a group, whose key leaves out the own number.
    private fun keyOf(
        recipients: List<String>,
        country: String?,
        own: OwnNumbers,
    ): String {
        val asStored =
            StoredMessage(
                ref = MessageRef(if (recipients.size > 1) MessageKind.MMS else MessageKind.SMS, 0),
                box = MessageBox.DRAFT,
                parties = recipients.map { Party(PartyRole.TO, it) },
                body = "",
                dateMs = 0,
                dateSentMs = null,
                isRead = true,
                subId = null,
                threadId = null,
            )
        return KeyMaker(formatter, own).chatKey(asStored, country)
    }
}
