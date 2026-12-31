// Makes a Notification of an alert's description. What is said and offered is decided in AlertTexts.

package com.itoolverse.sabsorted.messaging.alert

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.parser.AlertChannel

/** The product's name, for the plain alert alone: a resource is one of the things that may have failed. */
private const val PLAIN_TITLE = "SabSorted"
private const val QUIET_GROUP = "quiet:"

/** What an alert needs to know from the rest of the app. Each answers at once: no database, file or contacts. */
class AlertSources(
    val privacy: () -> AlertPrivacy,
    val replySims: ReplySims,
    /** The contact's name, if it is known already. */
    val nameOf: (NewAlert) -> String? = { null },
    val isSendSure: (AlertKey.Problem) -> Boolean = { false },
    val isReduced: () -> Boolean = { false },
)

private fun visibility(shade: Shade) =
    when (shade) {
        Shade.PUBLIC -> Notification.VISIBILITY_PUBLIC
        Shade.PRIVATE -> Notification.VISIBILITY_PRIVATE
        Shade.SECRET -> Notification.VISIBILITY_SECRET
    }

class AndroidAlertBuilder(
    private val context: Context,
    private val texts: AlertTexts,
    private val intents: AlertIntents,
    private val sources: AlertSources,
    private val channels: AlertChannels = AlertChannels(context),
    private val icon: () -> Int = { R.drawable.ic_alert },
) : AlertBuilder<Notification> {
    override fun channelOf(posting: Posting): String = made(channelFor(posting))

    override fun channelOf(channel: AlertChannel): String = made(channel.own())

    private fun made(channel: AlertChannelId): String {
        channels.ensure()
        return channel.id
    }

    // An alert that cannot be built is a message nobody hears of, whatever it was that failed.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    override fun build(posting: Posting): Notification {
        var description: AlertDescription? = null
        return try {
            channels.ensure()
            texts.describe(posting, facts(posting)).also { description = it }.let { styled(posting, it) }
        } catch (e: Throwable) {
            plain(posting, description)
        }
    }

    private fun facts(posting: Posting): AlertFacts {
        // Unread, it may be that app lock is on.
        val privacy = runCatching { sources.privacy() }.getOrDefault(AlertPrivacy(appLock = true))
        val facts =
            AlertFacts(
                privacy = privacy,
                isSendSure =
                    posting is Posting.Problem && runCatching { sources.isSendSure(posting.key) }.getOrDefault(false),
                isReduced = runCatching { sources.isReduced() }.getOrDefault(false),
            )
        if (posting !is Posting.Message) return facts
        return facts.copy(
            name = runCatching { sources.nameOf(posting.alert) }.getOrNull(),
            sim = simFor(posting, facts),
        )
    }

    // Asked only where a button would name it, so that no late answer changes an alert that has none.
    private fun simFor(
        posting: Posting.Message,
        facts: AlertFacts,
    ): ReplySim {
        val wouldReply =
            AlertButtons.of(posting, facts.copy(sim = ReplySim.Direct())).any { it.kind == TapKind.REPLY }
        return runCatching {
            if (wouldReply) {
                sources.replySims.of(posting.alert)
            } else {
                sources.replySims.drop(posting.tag)
                ReplySim.NotYet
            }
        }.getOrDefault(ReplySim.OpenChat)
    }

    private fun styled(
        posting: Posting,
        description: AlertDescription,
    ): Notification {
        val small = icon()
        val builder =
            Notification
                .Builder(context, description.channel.id)
                .setSmallIcon(small)
                .setColor(context.getColor(R.color.alert_accent))
                .setContentTitle(description.title)
                .setContentText(description.text)
                .setSubText(description.subText)
                .setCategory(if (description.isProblem) Notification.CATEGORY_ERROR else Notification.CATEGORY_MESSAGE)
                .setVisibility(visibility(description.shade))
                .setAutoCancel(description.autoCancel)
                .setContentIntent(intents.of(description.content))
        description.bigText?.let { builder.setStyle(Notification.BigTextStyle().bigText(it)) }
        description.swiped?.let { builder.setDeleteIntent(intents.of(it)) }
        description.publicTitle?.let {
            builder.setPublicVersion(
                Notification
                    .Builder(context, description.channel.id)
                    .setSmallIcon(small)
                    .setContentTitle(it)
                    .build(),
            )
        }
        description.whenMs?.let { builder.setWhen(it).setShowWhen(true) }
        if (description.number > 0) builder.setNumber(description.number)
        // Android would add buttons of its own, to open a link in the text among them.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setAllowSystemGeneratedContextualActions(false)
        description.buttons.forEach { builder.addAction(action(it, small)) }
        sounding(builder, posting.tag, description.group, description.isHeader, description.noise)
        return builder.build()
    }

    private fun action(
        button: AlertButton,
        small: Int,
    ): Notification.Action {
        val action =
            Notification.Action.Builder(
                Icon.createWithResource(context, small),
                button.label,
                intents.of(button.tap),
            )
        action.setAllowGeneratedReplies(false)
        if (button.tap.kind == TapKind.REPLY) {
            action.addRemoteInput(RemoteInput.Builder(REPLY_TEXT).setLabel(button.label).build())
        }
        if (button.tap.unlockFirst && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            action.setAuthenticationRequired(true)
        }
        return action.build()
    }

    /**
     * Android keeps quiet for one that says its group's summary sounds for it, and for a summary that says its
     * children do. So a silent alert needs a group, one of its own where the poster gives none.
     */
    private fun sounding(
        builder: Notification.Builder,
        tag: String,
        group: String?,
        isHeader: Boolean,
        noise: Noise,
    ) {
        builder.setOnlyAlertOnce(noise != Noise.AGAIN)
        when {
            isHeader -> {
                builder.setGroup(group).setGroupSummary(true)
                builder.setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            }

            noise == Noise.NONE -> {
                builder.setGroup(group ?: (QUIET_GROUP + tag))
                builder.setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            }

            else -> {
                builder.setGroup(group)
            }
        }
    }

    /**
     * Nothing that can fail but the intents, which are each tried alone. Its words are those the alert was to
     * have, if it got that far, as they were already cut to what may be shown. A last copy always has its text.
     */
    private fun plain(
        posting: Posting,
        description: AlertDescription?,
    ): Notification {
        val last = (posting as? Posting.Message)?.alert?.takeIf { it.content == AlertContent.LAST_COPY }
        val text = description?.text ?: last?.body?.take(BODY_CHARS)
        val builder =
            Notification
                .Builder(context, channelFor(posting).id)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(description?.title ?: PLAIN_TITLE)
                .setContentText(text)
                .setVisibility(if (last == null) Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_SECRET)
                .setAutoCancel(last == null && posting !is Posting.Header)
        if (last != null) builder.setStyle(Notification.BigTextStyle().bigText(text))
        val noise =
            when {
                !posting.sound -> Noise.NONE
                posting.again -> Noise.AGAIN
                else -> Noise.ONCE
            }
        sounding(builder, posting.tag, posting.group, posting is Posting.Header, noise)
        val kind = if (posting is Posting.Message) TapKind.MESSAGE else TapKind.APP
        runCatching { builder.setContentIntent(intents.of(AlertTap(kind, posting.tag, posting.heard))) }
        if (posting !is Posting.Header) {
            runCatching { builder.setDeleteIntent(intents.of(AlertTap(TapKind.SWIPED, posting.tag, posting.heard))) }
        }
        return builder.build()
    }
}
