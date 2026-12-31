// Who a message goes to, and whether as a picture message at all. Decided before anything is saved.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.OwnNumbers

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

/** A number with fewer digits is not one, whatever a SIM says. */
private const val OWN_DIGITS = 7

/**
 * [own] are this phone's numbers by SIM, null when they cannot be asked about. Two addresses with one [keyOf]
 * are one person.
 */
internal fun planSend(
    asked: Asked,
    limits: PictureLimits,
    own: Map<Int, String>?,
    keyOf: (String) -> String = { it },
): SendPlan {
    // Written in full where it was given so.
    val people =
        asked.recipients
            .filter { it.isNotBlank() }
            .groupBy(keyOf)
            .values
            .map { forms -> forms.firstOrNull { it.startsWith('+') } ?: forms.first() }
    val usable = own?.filterValues { number -> number.count(Char::isDigit) >= OWN_DIGITS }
    return when {
        people.isEmpty() -> SendPlan.Refused(PictureRefusal.NoRecipient)
        people.size == 1 -> if (asked.hasFiles) picture(people, limits) else SendPlan.Sms(people)
        !asked.asGroup -> separately(people, asked, usable)
        !limits.isGroupAllowed -> SendPlan.Refused(PictureRefusal.NoGroupMessages)
        asked.isListConfirmed -> picture(people, limits)
        else -> group(people, asked, limits, usable)
    }
}

// This phone gets no copy. A list of its own numbers alone was written to oneself, and stays.
private fun separately(
    people: List<String>,
    asked: Asked,
    own: Map<Int, String>?,
): SendPlan {
    val numbers = own?.takeUnless { asked.isListConfirmed }?.values.orEmpty()
    return when {
        asked.hasFiles -> SendPlan.Refused(PictureRefusal.SeparateWithFiles)
        isUnclear(people, numbers) -> SendPlan.Refused(PictureRefusal.OwnNumberUnclear)
        else -> SendPlan.Sms(people.filterNot(OwnNumbers(numbers)::isOwn).ifEmpty { people })
    }
}

// Two of the members could be this phone, and one of them may be somebody else.
private fun isUnclear(
    people: List<String>,
    own: Collection<String>,
) = own.any { number -> people.count(OwnNumbers(listOf(number))::isOwn) > 1 }

@Suppress("ReturnCount") // One for each thing that cannot be told.
private fun group(
    people: List<String>,
    asked: Asked,
    limits: PictureLimits,
    own: Map<Int, String>?,
): SendPlan {
    if (own?.get(asked.subId) == null) return SendPlan.Refused(PictureRefusal.OwnNumberUnknown)
    if (isUnclear(people, own.values)) return SendPlan.Refused(PictureRefusal.OwnNumberUnclear)
    val mine = OwnNumbers(own.values)
    val others = people.filterNot(mine::isOwn)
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
