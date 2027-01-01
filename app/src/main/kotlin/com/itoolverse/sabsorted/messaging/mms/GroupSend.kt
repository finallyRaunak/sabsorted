// Who a message goes to, and whether as a picture message at all. Decided before anything is saved.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OWN_ADDRESS_TOKEN
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.sender.senderIdentity

/** Why nothing was saved or sent, so that a screen can say so or ask. */
sealed interface PictureRefusal {
    /** Which SIMs are in cannot be told. */
    data object SimUnknown : PictureRefusal

    /** The chosen SIM is not in the phone. No other takes its place. */
    data object SimGone : PictureRefusal

    data object NoRecipient : PictureRefusal

    /** The network takes no picture messages. */
    data object NoPictureMessages : PictureRefusal

    /** The network takes no group messages. A separate SMS to each can be offered. */
    data object NoGroupMessages : PictureRefusal

    /** A picture or file to several people goes as a group message only, and the setting says separate SMS. */
    data object SeparateWithFiles : PictureRefusal

    /** This phone's number on that SIM is not known, so the person is to say that the list holds only others. */
    data object OwnNumberUnknown : PictureRefusal

    /** More than one of the members could be this phone. */
    data object OwnNumberUnclear : PictureRefusal

    data class TooManyPeople(
        val limit: Int,
    ) : PictureRefusal

    /** The whole message is over [limitBytes], and can be made no smaller. */
    data class TooLarge(
        val limitBytes: Int,
    ) : PictureRefusal

    /** Flight mode is on and Wi-Fi off. */
    data object FlightMode : PictureRefusal

    /** An attached file is gone or cannot be read. */
    data object Unreadable : PictureRefusal
}

/**
 * One key for one person, [address] read with [country]. With no country none is assumed: only the same digits in
 * the same form are one, for one copy too many is better than a person left out. A short number with a plus and
 * without is two, unless the country reads them as one.
 */
internal fun personKey(
    formatter: NumberFormatter,
    address: String,
    country: String?,
): String {
    val identity = senderIdentity(address) ?: return address
    return if (identity.startsWith(SHORT_PREFIX)) {
        shortKey(formatter, address, identity, country)
    } else {
        country?.let { KeyMaker(formatter, OwnNumbers()).senderKey(address, it)?.value } ?: identity
    }
}

// A sender's key drops the plus of a short number, which here would make one of two people.
private fun shortKey(
    formatter: NumberFormatter,
    address: String,
    identity: String,
    country: String?,
): String {
    val digits = identity.removePrefix(SHORT_PREFIX)
    val written = if (address.any { it in PLUS_SIGNS }) "+$digits" else digits
    val full = country?.let { formatter.toE164(written, it) }
    return if (full == null) SHORT_PREFIX + written else PHONE_PREFIX + full
}

internal sealed interface SendPlan {
    class Picture(
        val to: List<String>,
    ) : SendPlan {
        override fun toString() = "Picture(${to.size})"
    }

    /** No picture message: an SMS to each of [to], by the sending of SMS. */
    class Sms(
        val to: List<String>,
    ) : SendPlan {
        override fun toString() = "Sms(${to.size})"
    }

    class Refused(
        val reason: PictureRefusal,
    ) : SendPlan
}

/** What a tap asks for. [isListConfirmed]: the person has said that [recipients] holds only others. */
internal class Asked(
    val recipients: List<String>,
    val hasFiles: Boolean,
    val asGroup: Boolean,
    val subId: Int,
    val isListConfirmed: Boolean,
) {
    override fun toString() = "Asked(content hidden)"
}

private val SHORT_PREFIX = "${SenderKind.SHORT_CODE.name}:"
private val PHONE_PREFIX = "${SenderKind.PHONE_NUMBER.name}:"
private const val PLUS_SIGNS = "+\uFF0B"

/** A number with fewer digits is not one, whatever a SIM says. */
private const val OWN_DIGITS = 7

/**
 * This phone's [numbers] by SIM, each read with the country of its own SIM, and a recipient with the country of the
 * SIM the message goes out on. Only an equal key is this phone, so that no country is assumed here either.
 */
private class ThisPhone(
    private val numbers: Map<Int, String>,
    private val countries: Map<Int, String>,
    private val sending: Int,
    private val keyOf: (String, String?) -> String,
) {
    private val keys = numbers.map { (subId, number) -> keyOf(number, countries[subId]) }.toSet()

    fun key(address: String) = keyOf(address, countries[sending])

    fun isOwn(address: String) = address.equals(OWN_ADDRESS_TOKEN, ignoreCase = true) || key(address) in keys

    // Two of the members could be this phone, and one of them may be somebody else. Numbers that are all known
    // with their country code leave nothing to ask.
    fun isUnclear(people: List<String>) =
        numbers.any { (subId, number) ->
            val alike = people.filter(OwnNumbers(listOf(number))::isOwn)
            alike.size > 1 && !(isFull(keyOf(number, countries[subId])) && alike.all { isFull(key(it)) })
        }

    // A member looks like this phone, and a number without its country code leaves that unproven.
    fun mayBeOwn(people: List<String>) =
        people.filterNot(::isOwn).any { person ->
            numbers.any { (subId, number) ->
                OwnNumbers(listOf(number)).isOwn(person) &&
                    !(isFull(keyOf(number, countries[subId])) && isFull(key(person)))
            }
        }

    private fun isFull(key: String) = key.substringAfter(':').startsWith('+')
}

/**
 * [own] are this phone's numbers by SIM, null when they cannot be asked about. [countries] are those known of the
 * SIMs. Two addresses with one [keyOf], each read with a country, are one person.
 */
@Suppress("LongParameterList") // What the plan is made from.
internal fun planSend(
    asked: Asked,
    limits: PictureLimits,
    own: Map<Int, String>?,
    countries: Map<Int, String> = emptyMap(),
    keyOf: (String, String?) -> String = { address, _ -> address },
): SendPlan {
    val usable = own?.filterValues { number -> number.count(Char::isDigit) >= OWN_DIGITS }
    // A list that was confirmed to hold only others has nothing of this phone to be taken out.
    val mine = usable.takeUnless { asked.isListConfirmed }.orEmpty()
    val phone = ThisPhone(mine, countries, asked.subId, keyOf)
    // Written in full where it was given so.
    val people =
        asked.recipients
            .filter { it.isNotBlank() }
            .groupBy(phone::key)
            .values
            .map { forms -> forms.firstOrNull { it.startsWith('+') } ?: forms.first() }
    return when {
        people.isEmpty() -> SendPlan.Refused(PictureRefusal.NoRecipient)
        people.size == 1 -> if (asked.hasFiles) picture(people, limits) else SendPlan.Sms(people)
        !asked.asGroup -> separately(people, asked, phone)
        !limits.isGroupAllowed -> SendPlan.Refused(PictureRefusal.NoGroupMessages)
        asked.isListConfirmed -> picture(people, limits)
        usable?.get(asked.subId) == null -> SendPlan.Refused(PictureRefusal.OwnNumberUnknown)
        else -> group(people, asked, limits, phone)
    }
}

// This phone gets no copy. A list of its own numbers alone was written to oneself, and stays.
private fun separately(
    people: List<String>,
    asked: Asked,
    phone: ThisPhone,
): SendPlan =
    when {
        asked.hasFiles -> SendPlan.Refused(PictureRefusal.SeparateWithFiles)
        phone.isUnclear(people) -> SendPlan.Refused(PictureRefusal.OwnNumberUnclear)
        else -> SendPlan.Sms(people.filterNot(phone::isOwn).ifEmpty { people })
    }

private fun group(
    people: List<String>,
    asked: Asked,
    limits: PictureLimits,
    phone: ThisPhone,
): SendPlan {
    // A group lists everyone, so what cannot be told is asked about.
    if (phone.isUnclear(people) || phone.mayBeOwn(people)) {
        return SendPlan.Refused(PictureRefusal.OwnNumberUnclear)
    }
    val others = people.filterNot(phone::isOwn)
    return when {
        others.isEmpty() -> SendPlan.Refused(PictureRefusal.NoRecipient)
        others.size == 1 && !asked.hasFiles -> SendPlan.Sms(others)
        else -> picture(others, limits)
    }
}

private fun picture(
    to: List<String>,
    limits: PictureLimits,
): SendPlan =
    when {
        !limits.isEnabled -> SendPlan.Refused(PictureRefusal.NoPictureMessages)
        to.size > limits.maxRecipients -> SendPlan.Refused(PictureRefusal.TooManyPeople(limits.maxRecipients))
        else -> SendPlan.Picture(to)
    }
