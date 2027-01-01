// What one notification says, holds and does, before anything of Android is made of it.

package com.itoolverse.sabsorted.messaging.alert

/** What a touch of an alert or of one of its buttons asks for. */
enum class TapKind {
    /** The alert itself, of a message: open that message. */
    MESSAGE,

    /** Open a chat, or the app where the chat is not known. */
    CHAT,
    APP,

    /** The alert was swiped away. */
    SWIPED,
    MARK_READ,
    COPY,

    /** A button that takes the answer in the alert itself. */
    REPLY,
}

/**
 * Ids only, but for [code] (the code a Copy button copies) and [chatKey] (of a problem, whose tag does not say
 * which chat). Neither is printed.
 */
data class AlertTap(
    val kind: TapKind,
    val tag: String,
    val heard: Long,
    val index: Int = 0,
    val code: String? = null,
    val unlockFirst: Boolean = false,
    val subId: Int? = null,
    val slot: Int? = null,
    val chatKey: String? = null,
    /** The app lock is on: the app is to ask for it before it does this. */
    val asksApp: Boolean = false,
) {
    override fun toString() = "AlertTap($kind, $tag, $index)"
}

class AlertButton(
    val label: String,
    val tap: AlertTap,
    /** What a screen reader says where [label] alone does not tell what the button does. */
    val spoken: String? = null,
) {
    override fun toString() = "AlertButton($tap)"
}

/** How much of it a locked phone may show. */
enum class Shade { PUBLIC, PRIVATE, SECRET }

/** [NONE]: nothing is heard or popped up. [ONCE]: not over one of the same tag. [AGAIN]: over one as well. */
enum class Noise { NONE, ONCE, AGAIN }

@Suppress("LongParameterList") // Everything a notification is made of.
class AlertDescription(
    val channel: AlertChannelId,
    val title: String,
    val text: String?,
    val bigText: String?,
    val subText: String?,
    val shade: Shade,
    /** The title of what a locked phone shows in its place; it has nothing else. */
    val publicTitle: String?,
    val noise: Noise,
    val group: String?,
    val isHeader: Boolean,
    val autoCancel: Boolean,
    val content: AlertTap,
    val swiped: AlertTap?,
    val buttons: List<AlertButton>,
    val whenMs: Long?,
    val number: Int,
    val isProblem: Boolean,
) {
    override fun toString() = "AlertDescription($channel, $noise)"
}
