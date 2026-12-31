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
fun interface DraftKeys {
    suspend fun chatKey(
        address: String,
        subId: Int?,
    ): String?
}

/** Made by the same function that keys a stored message, so that one chat is never two. */
class NumberDraftKeys(
    private val formatter: NumberFormatter,
    private val simCountries: suspend () -> Map<Int, String>,
) : DraftKeys {
    override suspend fun chatKey(
        address: String,
        subId: Int?,
    ): String {
        val asStored =
            StoredMessage(
                ref = MessageRef(MessageKind.SMS, 0),
                box = MessageBox.DRAFT,
                parties = listOf(Party(PartyRole.TO, address)),
                body = "",
                dateMs = 0,
                dateSentMs = null,
                isRead = true,
                subId = subId,
                threadId = null,
            )
        val country = subId?.let { simCountries()[it] }
        return KeyMaker(formatter, OwnNumbers()).chatKey(asStored, country)
    }
}
