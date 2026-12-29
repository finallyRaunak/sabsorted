// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.itoolverse.sabsorted.parser.Category

private const val ORDER_SEPARATOR = ","

/** Where each setting is kept. A name, once released, is never changed or used for something else. */
internal val SETTINGS_FIELDS: List<PreferenceField<AppSettings, *>> =
    listOf(
        enumField("theme", { theme }, { copy(theme = it) }),
        enumField("colour", { colour }, { copy(colour = it) }),
        enumField("language", { language }, { copy(language = it) }),
        enumField("swipe_right", { swipeRight }, { copy(swipeRight = it) }),
        enumField("swipe_left", { swipeLeft }, { copy(swipeLeft = it) }),
        categoryOrderField("category_order"),
        stringSetField(
            "hidden_categories",
            { hiddenCategories },
            { copy(hiddenCategories = it) },
            { stored -> TAB_CATEGORIES.filter { it.name in stored }.toSet() },
            { hidden, before ->
                val unknown = before.filter { enumNamed<Category>(it) == null }
                (hidden.filter { it in TAB_CATEGORIES }.map { it.name } + unknown).toSet()
            },
        ),
        booleanField("show_tags", { showTags }, { copy(showTags = it) }),
        booleanField("copy_codes_automatically", { copyCodesAutomatically }, { copy(copyCodesAutomatically = it) }),
        booleanField("copy_codes_while_locked", { copyCodesWhileLocked }, { copy(copyCodesWhileLocked = it) }),
        booleanField("copy_button_in_alerts", { copyButtonInAlerts }, { copy(copyButtonInAlerts = it) }),
        booleanField("delete_old_codes", { deleteOldCodes }, { copy(deleteOldCodes = it) }),
        booleanField("lock_code_list", { lockCodeList }, { copy(lockCodeList = it) }),
        enumField("undo_time", { undoTime }, { copy(undoTime = it) }),
        booleanField("delivery_reports", { deliveryReports }, { copy(deliveryReports = it) }),
        booleanField("signature_on", { signatureOn }, { copy(signatureOn = it) }),
        stringField("signature", { signature }, { copy(signature = it) }, ::Signature, Signature::text),
        enumField("new_chat_sim", { newChatSim }, { copy(newChatSim = it) }),
        booleanField("sound_when_sent", { soundWhenSent }, { copy(soundWhenSent = it) }),
        booleanField("download_pictures", { downloadPictures }, { copy(downloadPictures = it) }),
        booleanField("download_while_roaming", { downloadWhileRoaming }, { copy(downloadWhileRoaming = it) }),
        enumField("group_sending", { groupSending }, { copy(groupSending = it) }),
        optionalIntField("picture_size_limit_kb", { pictureSizeLimitKb }, { copy(pictureSizeLimitKb = it) }),
        enumField("bin_limit", { binLimit }, { copy(binLimit = it) }),
        enumField("lock_after", { lockAfter }, { copy(lockAfter = it) }),
        booleanField("hide_on_lock_screen", { hideOnLockScreen }, { copy(hideOnLockScreen = it) }),
        booleanField("block_screenshots", { blockScreenshots }, { copy(blockScreenshots = it) }),
        booleanField("hide_amounts", { hideAmounts }, { copy(hideAmounts = it) }),
        booleanField("weekly_backup", { weeklyBackup }, { copy(weeklyBackup = it) }),
        booleanField("backup_copy_reminder", { backupCopyReminder }, { copy(backupCopyReminder = it) }),
    )

/** Every tab once: one that the list lacks goes to its default place, so none can vanish. */
private fun everyTab(order: List<Category>): List<Category> {
    val all = order.filter { it in TAB_CATEGORIES }.distinct().toMutableList()
    TAB_CATEGORIES.forEachIndexed { place, category ->
        if (category !in all) all.add(minOf(place, all.size), category)
    }
    return all
}

private fun categoryOrderField(name: String) =
    PreferenceField<AppSettings, List<Category>>(
        name,
        { categoryOrder },
        { copy(categoryOrder = it) },
        { stored -> (stored as? String)?.let { everyTab(namesIn(it).mapNotNull(::enumNamed)) } },
        { key, order -> writeOrder(key, order) },
    )

private fun namesIn(stored: String) = stored.split(ORDER_SEPARATOR)

/** Names this version does not know stay, after the others. */
private fun MutablePreferences.writeOrder(
    key: String,
    order: List<Category>,
) {
    val preference = stringPreferencesKey(key)
    val before = (asMap()[preference] as? String)?.let(::namesIn).orEmpty()
    val unknown = before.filter { enumNamed<Category>(it) == null }
    this[preference] = (everyTab(order).map { it.name } + unknown).joinToString(ORDER_SEPARATOR)
}
