// Reading what an alert's intent asks for, and opening what a tap on it means (ALERT-6).

package com.itoolverse.sabsorted.messaging.alert

import android.app.RemoteInput
import android.content.Intent
import com.itoolverse.sabsorted.data.model.MessageRef

private const val MOST_TAG = 100
private const val MOST_REPLY = 20_000
private const val MOST_CHAT_KEY = 5_000
private const val LAST_FIELDS = 3
private const val PROBLEM_FIELDS = 2

/**
 * One checked intent of an alert. [key] is null for the summary and a group's header. [text] is what was typed
 * into the alert, one character longer than allowed where it was longer.
 */
@Suppress("LongParameterList") // One value for each thing an alert's intent holds.
class AlertWant(
    val kind: TapKind,
    val tag: String,
    val heard: Long,
    val key: AlertKey?,
    val code: String?,
    val unlockFirst: Boolean,
    val subId: Int?,
    val isSimShown: Boolean,
    val chatKey: String?,
    val text: String?,
) {
    override fun toString() = "AlertWant($kind, $tag)"

    /** What the screen is to show. */
    fun target(): OpenTarget {
        val message = (key as? AlertKey.Row)?.let { OpenTarget.Message(it.ref, it.arrivedMs) }
        return when {
            kind == TapKind.APP -> OpenTarget.App
            kind != TapKind.CHAT -> message ?: OpenTarget.App
            chatKey != null -> OpenTarget.Chat(chatKey, null)
            message != null -> OpenTarget.Chat(null, message)
            else -> OpenTarget.App
        }
    }
}

sealed interface OpenTarget {
    /** By kind, id and date: an id used again is not the same message. */
    data class Message(
        val ref: MessageRef,
        val dateMs: Long,
    ) : OpenTarget

    /** A chat, by its key, or else the one [message] is in. */
    data class Chat(
        val chatKey: String?,
        val message: Message?,
    ) : OpenTarget {
        override fun toString() = "Chat($message)"
    }

    data object App : OpenTarget
}

private fun keyOfTag(tag: String): AlertKey? {
    val fields = tag.split(':')
    val row = markedKey(tag)
    val kind = ProblemKind.entries.firstOrNull { it.name == fields[0] }
    return when {
        row is AlertKey.Row -> {
            row.takeIf { it.ref.id > 0 }
        }

        row != null -> {
            row
        }

        fields[0] == "LAST" && fields.size == LAST_FIELDS -> {
            fields[2].toIntOrNull()?.let {
                AlertKey.LastCopy(fields[1], it)
            }
        }

        kind != null && fields.size == PROBLEM_FIELDS -> {
            fields[1].toLongOrNull()?.let { AlertKey.Problem(kind, it) }
        }

        else -> {
            null
        }
    }
}

/** Null for anything that is not an intent of one of our alerts. Never throws. */
fun alertWant(
    action: String?,
    extra: (String) -> Any?,
    reply: () -> CharSequence? = { null },
): AlertWant? {
    fun read(name: String) = runCatching { extra(name) }.getOrNull()
    val kind = TapKind.entries.firstOrNull { it.name == action }
    val tag = (read(EXTRA_TAG) as? String)?.takeIf { it.length <= MOST_TAG }
    val heard = read(EXTRA_HEARD) as? Long
    val key = tag?.let(::keyOfTag)
    // The summary and the headers are ours, and have no key.
    val ours = tag?.takeIf { key != null || it == SUMMARY_TAG || it.startsWith(HEADER_PREFIX) }
    if (kind == null || heard == null || ours == null) return null
    return AlertWant(
        kind = kind,
        tag = ours,
        heard = heard,
        key = key,
        code = (read(EXTRA_CODE) as? String)?.takeIf { it.isNotEmpty() && it.length <= CODE_CHARS },
        unlockFirst = read(EXTRA_UNLOCK) == true,
        subId = read(EXTRA_SUB) as? Int,
        isSimShown = read(EXTRA_SIM_SHOWN) == true,
        chatKey = (read(EXTRA_CHAT) as? String)?.takeIf { it.isNotEmpty() && it.length <= MOST_CHAT_KEY },
        text = runCatching { reply()?.take(MOST_REPLY + 1)?.toString() }.getOrNull(),
    )
}

/** The answer is taken only from where Android puts what was typed. */
@Suppress("DEPRECATION") // The typed getters are newer than the oldest Android the app runs on.
fun Intent.alertWant(): AlertWant? =
    alertWant(runCatching { action }.getOrNull(), { extras?.get(it) }) {
        RemoteInput.getResultsFromIntent(this)?.getCharSequence(REPLY_TEXT)
    }
