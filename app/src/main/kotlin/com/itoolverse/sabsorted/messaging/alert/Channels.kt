package com.itoolverse.sabsorted.messaging.alert

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.parser.AlertChannel

// Android's numbers: with no sound and no pop-up, with a sound, and with both.
private const val LOW = 2
private const val DEFAULT = 3
private const val HIGH = 4

/**
 * The channels (ALERT-1). A phone keeps a channel as it was first made and lets the person alone change it, so
 * an id stays for good and a change of loudness needs a new id.
 */
enum class AlertChannelId(
    val id: String,
    val importance: Int,
    @param:StringRes val title: Int,
    @param:StringRes val about: Int,
) {
    CODES("codes", HIGH, R.string.channel_codes, R.string.channel_codes_about),
    PEOPLE("people", HIGH, R.string.channel_people, R.string.channel_people_about),
    MONEY("money", DEFAULT, R.string.channel_money, R.string.channel_money_about),
    ORDERS("orders", DEFAULT, R.string.channel_orders, R.string.channel_orders_about),
    OFFERS("offers", LOW, R.string.channel_offers, R.string.channel_offers_about),

    // With a sound: the poster judges by it whether a code already seen here has rung.
    OTHER("other", DEFAULT, R.string.channel_other, R.string.channel_other_about),
    SPAM("spam", LOW, R.string.channel_spam, R.string.channel_spam_about),
    PROBLEMS("problems", HIGH, R.string.channel_problems, R.string.channel_problems_about),
}

/**
 * Makes the channels. The lead calls [ensureAll] at each start and when the phone's language changes, which
 * renames them; a channel that is there keeps what the person set.
 */
class AlertChannels(
    private val context: Context,
) {
    @Volatile
    private var isMade = false

    fun ensure() {
        if (!isMade) ensureAll()
    }

    fun ensureAll() {
        val channels =
            AlertChannelId.entries.map {
                // Without its channel an alert is dropped, so one is made even where its name cannot be read.
                val name = runCatching { context.getString(it.title) }.getOrDefault(it.id)
                NotificationChannel(it.id, name, it.importance).apply {
                    description = runCatching { context.getString(it.about) }.getOrNull()
                }
            }
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(channels)
        isMade = true
    }
}

/** Made without a sound. */
internal val AlertChannel.isQuiet: Boolean
    get() = own().importance < DEFAULT

internal fun AlertChannel.own(): AlertChannelId =
    when (this) {
        AlertChannel.CODES -> AlertChannelId.CODES
        AlertChannel.SPAM -> AlertChannelId.SPAM
        AlertChannel.OFFERS -> AlertChannelId.OFFERS
        AlertChannel.PEOPLE -> AlertChannelId.PEOPLE
        AlertChannel.MONEY -> AlertChannelId.MONEY
        AlertChannel.ORDERS -> AlertChannelId.ORDERS
        AlertChannel.OTHER -> AlertChannelId.OTHER
    }

/** A code always goes on codes. A last copy otherwise goes with the problems, which is less likely switched off. */
internal fun channelFor(posting: Posting): AlertChannelId =
    when (posting) {
        is Posting.Message -> {
            val alert = posting.alert
            when {
                alert.isOfCode -> AlertChannelId.CODES
                alert.content == AlertContent.LAST_COPY -> AlertChannelId.PROBLEMS
                else -> alert.channel.own()
            }
        }

        is Posting.Header, is Posting.Summary -> {
            AlertChannelId.OTHER
        }

        is Posting.Problem -> {
            AlertChannelId.PROBLEMS
        }
    }
