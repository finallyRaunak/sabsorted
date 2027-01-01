// The settings as the file holds them, by the names of the settings file, and back.

package com.itoolverse.sabsorted.backup.run

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SETTINGS_FIELDS
import com.itoolverse.sabsorted.data.settings.read

private const val LIST_SEPARATOR = ","

/** What is not set is left out. */
fun settingsValues(settings: AppSettings): Map<String, String> =
    with(settings) {
        mapOf(
            "theme" to theme.name,
            "colour" to colour.name,
            "language" to language.name,
            "swipe_right" to swipeRight.name,
            "swipe_left" to swipeLeft.name,
            "category_order" to categoryOrder.joinToString(LIST_SEPARATOR) { it.name },
            "hidden_categories" to hiddenCategories.joinToString(LIST_SEPARATOR) { it.name },
            "show_tags" to showTags,
            "copy_codes_automatically" to copyCodesAutomatically,
            "copy_codes_while_locked" to copyCodesWhileLocked,
            "copy_button_in_alerts" to copyButtonInAlerts,
            "delete_old_codes" to deleteOldCodes,
            "lock_code_list" to lockCodeList,
            "undo_time" to undoTime.name,
            "delivery_reports" to deliveryReports,
            "signature_on" to signatureOn,
            "signature" to signature.text,
            "new_chat_sim" to newChatSim.name,
            "sound_when_sent" to soundWhenSent,
            "download_pictures" to downloadPictures,
            "download_while_roaming" to downloadWhileRoaming,
            "group_sending" to groupSending.name,
            "picture_size_limit_kb" to pictureSizeLimitKb,
            "bin_limit" to binLimit.name,
            "lock_after" to lockAfter.name,
            "hide_on_lock_screen" to hideOnLockScreen,
            "block_screenshots" to blockScreenshots,
            "hide_amounts" to hideAmounts,
            "weekly_backup" to weeklyBackup,
            "backup_copy_reminder" to backupCopyReminder,
        ).mapNotNull { (name, value) -> value?.toString()?.ifEmpty { null }?.let { name to it } }.toMap()
    }

/**
 * The settings a file holds: a default for whatever it leaves out, and for a name or value this version does not
 * know.
 */
fun settingsOf(values: Map<String, String>): AppSettings = SETTINGS_FIELDS.read(AppSettings(), preferencesOf(values))

private fun preferencesOf(values: Map<String, String>): Preferences {
    val preferences = mutablePreferencesOf()
    values.forEach { (name, value) ->
        val number = value.toIntOrNull()
        val flag = value.toBooleanStrictOrNull()
        when {
            name == "hidden_categories" -> {
                preferences[stringSetPreferencesKey(name)] = value.split(LIST_SEPARATOR).toSet()
            }

            name == "picture_size_limit_kb" && number != null -> {
                preferences[intPreferencesKey(name)] = number
            }

            // The person's own words stay text, whatever they say.
            name != "signature" && flag != null -> {
                preferences[booleanPreferencesKey(name)] = flag
            }

            else -> {
                preferences[stringPreferencesKey(name)] = value
            }
        }
    }
    return preferences
}
