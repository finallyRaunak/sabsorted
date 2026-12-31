package com.itoolverse.sabsorted.messaging.send

import android.content.Intent
import android.net.Uri

internal const val MOST_TEXT = 20_000
internal const val MOST_RECIPIENTS = 100
internal const val MOST_ATTACHMENTS = 20
private const val MOST_SUBJECT = 200
private const val MOST_NUMBER = 40
private const val MOST_NAMED = 100
private const val MOST_ADDRESS = 2_000

/** How much of a text is looked at: room for what is taken out of it. */
private const val TEXT_WINDOW = 2 * MOST_TEXT

private val ACTIONS =
    setOf(Intent.ACTION_SENDTO, Intent.ACTION_VIEW, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)

/** Of the providers that would answer this app, by its own rights, with what the sharing app may not read. */
private val GUARDED =
    setOf(
        "sms",
        "mms",
        "mms-sms",
        "telephony",
        "icc",
        "contacts",
        "com.android.contacts",
        "call_log",
        "call_log_shadow",
        "com.android.voicemail",
        "com.android.blockednumber",
    )

/** The part of a request that was too long or too many, and was left off. The person is to be told. */
enum class ComposeCut { RECIPIENTS, TEXT, SUBJECT, ATTACHMENTS }

/**
 * What another app asks to have in a new message. Nothing is sent or saved by it. [notNumbers] were named as
 * recipients and are no phone numbers: they are shown, and never sent to as they are. [refusedAttachments] counts
 * what was offered as an attachment and will not be read.
 */
@Suppress("LongParameterList") // One value for each thing a request can name.
class ComposeRequest(
    val recipients: List<String> = emptyList(),
    val notNumbers: List<String> = emptyList(),
    val body: String = "",
    val subject: String = "",
    val attachments: List<String> = emptyList(),
    val cut: Set<ComposeCut> = emptySet(),
    val refusedAttachments: Int = 0,
) {
    val isEmpty
        get() = listOf(recipients, notNumbers, attachments).all { it.isEmpty() } && body.isEmpty() && subject.isEmpty()

    override fun toString() = "ComposeRequest(content hidden)"
}

/**
 * An intent of another app, as far as it is read. [link] is its data as written. Each of [extra] and [addressOf]
 * may throw. [addressOf] answers null for what is not an address.
 */
class OutsideIntent(
    val action: String?,
    val link: String?,
    val extra: (String) -> Any?,
    val addressOf: (Any) -> String?,
) {
    override fun toString() = "OutsideIntent(content hidden)"
}

// Reading the extras of a stranger can throw, for each of them.
@Suppress("DEPRECATION") // The typed getters are newer than the oldest Android the app runs on.
fun Intent.outside() =
    OutsideIntent(
        action = action,
        link = runCatching { dataString }.getOrNull(),
        extra = { extras?.get(it) },
        addressOf = { (it as? Uri)?.toString() },
    )

/**
 * The name under which a screen adds a request's text to a draft, so that it is added once. [saved] is what the
 * screen kept of it: give it back when the screen is made again. Null when nothing is to be added, as for a
 * screen opened again from the list of recent apps with nothing kept.
 */
fun handInName(
    saved: String?,
    isFromHistory: Boolean,
    newName: () -> String,
): String? = saved ?: if (isFromHistory) null else newName()

/**
 * Whether an attachment may be read from [address]: a content address of a provider that gives this app nothing
 * the sharing app could not read itself. Never a file.
 */
internal fun isAttachable(
    address: String,
    ownPackage: String,
): Boolean {
    if (!address.startsWith("content://") || address.length > MOST_ADDRESS || address.any(::isOdd)) return false
    val written = address.removePrefix("content://").takeWhile { it !in "/?#" }
    // What stands before an @ names a user of the phone, not the provider.
    val authority = percentDecoded(written).substringAfterLast('@').lowercase()
    val isOurs = authority == ownPackage || authority.startsWith("$ownPackage.")
    return authority.isNotEmpty() && authority.none(::isOdd) && authority !in GUARDED && !isOurs
}

// Android ends the authority at a backslash too; the others no address of a provider holds as written.
private fun isOdd(char: Char) = char == '\\' || char.isWhitespace() || char.isISOControl()

/**
 * Reads [intent]; whatever is in it, the answer is a request within limits. Of several texts one is taken: the
 * `sms_body` extra, else the body of the link, else the extra text. The number of the link wins over `address`.
 */
fun composeRequest(
    intent: OutsideIntent,
    ownPackage: String,
): ComposeRequest = if (intent.action in ACTIONS) Reading(intent, ownPackage).request() else ComposeRequest()

private class Reading(
    private val intent: OutsideIntent,
    private val ownPackage: String,
) {
    private val cut = mutableSetOf<ComposeCut>()
    private var refused = 0

    fun request(): ComposeRequest {
        val link = readLink(intent.link)
        if (link?.isPathCut == true) cut += ComposeCut.RECIPIENTS
        if (link?.isQueryCut == true) cut += ComposeCut.TEXT
        val named = link?.recipients.orEmpty().ifEmpty { separated(text("address")) }
        val (numbers, others) = named.map { it.trim() }.filter { it.isNotEmpty() }.partition { asNumber(it) != null }
        val body =
            listOf({ text("sms_body") }, { link?.body.orEmpty() }, { text(Intent.EXTRA_TEXT) })
                .firstNotNullOfOrNull { read -> cleaned(read()).takeIf { it.isNotEmpty() } }
                .orEmpty()
        val subject = cleaned(text(Intent.EXTRA_SUBJECT).ifEmpty { link?.subject.orEmpty() })
        return ComposeRequest(
            recipients = few(numbers.mapNotNull(::asNumber)),
            notNumbers = few(others.map { shortened(cleaned(it), MOST_NAMED, ComposeCut.RECIPIENTS) }),
            body = shortened(body, MOST_TEXT, ComposeCut.TEXT),
            subject = shortened(subject, MOST_SUBJECT, ComposeCut.SUBJECT),
            attachments = attachments(),
            cut = cut,
            refusedAttachments = refused,
        )
    }

    private fun extra(name: String): Any? = runCatching { intent.extra(name) }.getOrNull()

    // One text, or each of a list once, on lines of their own.
    private fun text(name: String): String =
        runCatching {
            val value = extra(name)
            val all = if (value is List<*>) value else listOf(value)
            val kept = linkedSetOf<String>()
            var room = TEXT_WINDOW
            for (one in all.asSequence().filterIsInstance<CharSequence>()) {
                if (one.length > room) cut += if (name == Intent.EXTRA_SUBJECT) ComposeCut.SUBJECT else ComposeCut.TEXT
                val part = one.subSequence(0, minOf(one.length, room)).toString()
                if (part.isNotEmpty() && kept.add(part)) room -= part.length
                if (room <= 0) break
            }
            kept.joinToString("\n")
        }.getOrDefault("")

    private fun separated(written: String) = written.split(',', ';')

    private fun few(all: List<String>): List<String> {
        val once = all.distinct()
        if (once.size > MOST_RECIPIENTS) cut += ComposeCut.RECIPIENTS
        return once.take(MOST_RECIPIENTS)
    }

    private fun shortened(
        text: String,
        most: Int,
        what: ComposeCut,
    ): String {
        if (text.length <= most) return text
        cut += what
        val end = if (text[most - 1].isHighSurrogate()) most - 1 else most
        return text.substring(0, end)
    }

    private fun attachments(): List<String> {
        val kept = linkedSetOf<String>()
        runCatching {
            val value = extra(Intent.EXTRA_STREAM)
            val all = if (value is List<*>) value else listOfNotNull(value)
            for (one in all) {
                val address = one?.let { runCatching { intent.addressOf(it) }.getOrNull() }
                if (address == null || !isAttachable(address, ownPackage)) {
                    refused++
                } else if (address !in kept && kept.size == MOST_ATTACHMENTS) {
                    cut += ComposeCut.ATTACHMENTS
                } else {
                    kept += address
                }
            }
        }
        return kept.toList()
    }
}

/** [written] as a phone number without its spacing, or null when it is none. Nothing is guessed from letters. */
internal fun asNumber(written: String): String? {
    val number = written.filterNot { it in " -()." }
    val isMadeOfThem = number.indices.all { number[it] in "0123456789*#" || (it == 0 && number[it] == '+') }
    val hasDigit = number.any { it in '0'..'9' }
    return number.takeIf { isMadeOfThem && hasDigit && number.length <= MOST_NUMBER }
}

// Line ends are made one kind; other control characters are no part of a message.
private fun cleaned(text: String) =
    text
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .filter { it == '\n' || it == '\t' || !it.isISOControl() }
