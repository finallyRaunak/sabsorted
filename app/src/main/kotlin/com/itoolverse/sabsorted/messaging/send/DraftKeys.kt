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
    /** The country that numbers are read with on the SIM [subId], as set by hand or else by the SIM. */
    suspend fun countryOfSim(subId: Int?): String? = null

    suspend fun chatKey(
        address: String,
        subId: Int?,
    ): String?

    /**
     * The key that today's rules give a chat with [recipients]. Null where it depends on the country of a SIM: a
     * number in local form may be another person's in another country.
     */
    suspend fun chatKeyNow(recipients: List<String>): String?

    /** The key of a group with [recipients], read with the country of the SIM [subId]. */
    suspend fun chatKeyOn(
        recipients: List<String>,
        subId: Int?,
    ): String?
}

/** Made by the same function that keys a stored message, so that one chat is never two. */
class NumberDraftKeys(
    private val formatter: NumberFormatter,
    private val simCountries: suspend () -> Map<Int, String>,
    private val ownNumbers: suspend () -> OwnNumbers,
) : DraftKeys {
    override suspend fun countryOfSim(subId: Int?): String? = subId?.let { simCountries()[it] }

    override suspend fun chatKey(
        address: String,
        subId: Int?,
    ): String = keyOf(listOf(address), countryOfSim(subId), OwnNumbers())

    override suspend fun chatKeyOn(
        recipients: List<String>,
        subId: Int?,
    ): String = keyOf(recipients, countryOfSim(subId), ownNumbers())

    override suspend fun chatKeyNow(recipients: List<String>): String? {
        val isAnywhereTheSame = recipients.all { it.trim().startsWith("+") }
        return if (isAnywhereTheSame) keyOf(recipients, country = null, ownNumbers()) else null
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
