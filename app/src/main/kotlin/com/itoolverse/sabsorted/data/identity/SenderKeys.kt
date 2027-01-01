// Who a person or sender is (DATA-41). Numbers are never shortened in a key: two people in two countries
// can share their last 10 digits.

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.sender.senderIdentity

/** The chat of every message that names no party. */
const val UNKNOWN_CHAT = "UNKNOWN_SENDER"

private const val CHAT_SEPARATOR = "\n"
private const val DEFAULT_COUNTRY = "IN"
private const val LAST_DIGITS = 10

private val PHONE_PREFIX = "${SenderKind.PHONE_NUMBER.name}:"
private val SHORT_PREFIX = "${SenderKind.SHORT_CODE.name}:"
private val HEADER_PREFIX = "${SenderKind.BUSINESS_HEADER.name}:"

/** [assumed] is true when the number had no country code and no country was known, so India was used. */
class SenderKey(
    val value: String,
    val assumed: Boolean,
) {
    override fun toString() = "SenderKey(content hidden)"
}

/**
 * The key that rules act on. One made with a country assumed may be of somebody else while a SIM of another
 * country is in, and then none does.
 */
fun keyThatActs(
    key: String?,
    assumed: Boolean,
    anyAbroad: Boolean,
): String? = key.takeUnless { assumed && anyAbroad }

/** The one function that makes keys. */
class KeyMaker(
    private val formatter: NumberFormatter,
    private val ownNumbers: OwnNumbers,
) {
    /** [country]: recorded for the message or set for its SIM; null means India, and the key is assumed. */
    fun senderKey(
        sender: String?,
        country: String?,
    ): SenderKey? {
        val identity = senderIdentity(sender) ?: return null
        val number = identity.removePrefix(PHONE_PREFIX)
        val isLocal = identity.startsWith(PHONE_PREFIX) && !number.startsWith("+")
        val full = if (isLocal) formatter.toE164(number, country ?: DEFAULT_COUNTRY) else null
        return if (full == null) {
            SenderKey(identity, assumed = false)
        } else {
            SenderKey(PHONE_PREFIX + full, assumed = country == null)
        }
    }

    /** The other parties of the chat, sorted, one to a line. A chat is all messages with the same key. */
    fun chatKey(
        message: StoredMessage,
        country: String?,
    ): String {
        val parties =
            if (message.ref.kind == MessageKind.SMS) message.parties else otherParties(message)
        val keys = parties.mapNotNull { chatParty(it.address, country) }.distinct().sorted()
        return if (keys.isEmpty()) UNKNOWN_CHAT else keys.joinToString(CHAT_SEPARATOR)
    }

    // A picture message to oneself has nobody else in it, and then keeps the chat of the own number.
    private fun otherParties(message: StoredMessage): List<Party> {
        val incoming = message.box.isIncoming
        val named = message.parties.filter { incoming || it.role != PartyRole.FROM }
        return named.filterNot { ownNumbers.isOwn(it.address) }.ifEmpty {
            named.filterNot { it.address.equals(OWN_ADDRESS_TOKEN, ignoreCase = true) }
        }
    }

    // A business header is kept whole, so that other operator letters make another chat.
    private fun chatParty(
        address: String,
        country: String?,
    ): String? {
        val key = senderKey(address, country)?.value ?: return null
        val whole =
            if (key.startsWith(HEADER_PREFIX)) {
                // Only spaces and unseen characters can stand around a header.
                val header = address.trim { !isHeaderChar(it) }
                HEADER_PREFIX + header.map { if (it in 'a'..'z') it.uppercaseChar() else it }.joinToString("")
            } else {
                key
            }
        return whole.replace(CHAT_SEPARATOR, "\\n")
    }

    private fun isHeaderChar(char: Char) = char == '-' || char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9'
}

fun isGroupChat(chatKey: String): Boolean = CHAT_SEPARATOR in chatKey

/** The last 10 digits of a phone number or short code, or null when [number] is not one. */
fun lastTen(number: String): String? {
    val identity = senderIdentity(number) ?: return null
    val isNumber = identity.startsWith(PHONE_PREFIX) || identity.startsWith(SHORT_PREFIX)
    return if (isNumber) identity.substringAfter(':').removePrefix("+").takeLast(LAST_DIGITS) else null
}

/** Whether [address] is a phone number written without a country code, whose key hangs on a country. */
fun isLocalNumber(address: String): Boolean {
    val identity = senderIdentity(address) ?: return false
    return identity.startsWith(PHONE_PREFIX) && !identity.removePrefix(PHONE_PREFIX).startsWith("+")
}
