// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The settings of version 1 with their defaults, as docs/requirements-v1.md names them.

package com.itoolverse.sabsorted.data.settings

import com.itoolverse.sabsorted.parser.Category

enum class Theme { SYSTEM, LIGHT, DARK }

enum class Colour { BLUE, MINT, IRIS, ROSE, AMBER }

enum class Language { SYSTEM, ENGLISH, HINDI }

/** [MARK_READ] marks a read row unread. */
enum class SwipeAction { MARK_READ, ARCHIVE, DELETE, NOTHING }

@Suppress("MagicNumber") // Each number is named by its choice.
enum class UndoTime(
    val seconds: Int,
) {
    OFF(0),
    SECONDS_3(3),
    SECONDS_5(5),
    SECONDS_10(10),
}

enum class NewChatSim { PHONE_DEFAULT, SIM_1, SIM_2, ASK }

enum class GroupSending { GROUP_MESSAGE, SEPARATE_SMS }

/** How long a message stays in the recycle bin; [days] is null for never. */
@Suppress("MagicNumber") // Each number is named by its choice.
enum class BinLimit(
    val days: Int?,
) {
    DAYS_7(7),
    DAYS_30(30),
    DAYS_90(90),
    NEVER(null),
}

/** How long away before the app locks again. */
@Suppress("MagicNumber") // Each number is named by its choice.
enum class LockAfter(
    val minutes: Int,
) {
    AT_ONCE(0),
    ONE_MINUTE(1),
    FIVE_MINUTES(5),
}

/** The person's own words, so never printed. */
class Signature(
    val text: String,
) {
    override fun equals(other: Any?) = other is Signature && other.text == text

    override fun hashCode() = text.hashCode()

    override fun toString() = "Signature(content hidden)"
}

/** The categories that have a tab, in their default order. All is always first and is not one of them. */
val TAB_CATEGORIES = listOf(Category.PEOPLE, Category.MONEY, Category.ORDERS, Category.OFFERS, Category.OTP)

/**
 * What the person chose in Settings. The app lock switch is not here: it is state of this phone, which a
 * restore never changes ([PhoneState]).
 */
data class AppSettings(
    val theme: Theme = Theme.SYSTEM,
    val colour: Colour = Colour.BLUE,
    val language: Language = Language.SYSTEM,
    val swipeRight: SwipeAction = SwipeAction.MARK_READ,
    val swipeLeft: SwipeAction = SwipeAction.ARCHIVE,
    val categoryOrder: List<Category> = TAB_CATEGORIES,
    val hiddenCategories: Set<Category> = emptySet(),
    val showTags: Boolean = true,
    val copyCodesAutomatically: Boolean = false,
    val copyCodesWhileLocked: Boolean = false,
    val copyButtonInAlerts: Boolean = true,
    val deleteOldCodes: Boolean = false,
    val lockCodeList: Boolean = false,
    val undoTime: UndoTime = UndoTime.OFF,
    val deliveryReports: Boolean = false,
    val signatureOn: Boolean = false,
    val signature: Signature = Signature(""),
    val newChatSim: NewChatSim = NewChatSim.PHONE_DEFAULT,
    val soundWhenSent: Boolean = false,
    val downloadPictures: Boolean = true,
    val downloadWhileRoaming: Boolean = false,
    val groupSending: GroupSending = GroupSending.GROUP_MESSAGE,
    /** Null follows the network's limit. */
    val pictureSizeLimitKb: Int? = null,
    val binLimit: BinLimit = BinLimit.DAYS_30,
    val lockAfter: LockAfter = LockAfter.ONE_MINUTE,
    val hideOnLockScreen: Boolean = true,
    val blockScreenshots: Boolean = false,
    val hideAmounts: Boolean = false,
    /** Takes effect once a backup passphrase is set. */
    val weeklyBackup: Boolean = true,
    val backupCopyReminder: Boolean = true,
)
