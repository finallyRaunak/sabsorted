// The settings as the file holds them, by the names of the settings file, and back.

package com.itoolverse.sabsorted.backup.run

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SETTINGS_FIELDS
import com.itoolverse.sabsorted.data.settings.read

private const val LIST_SEPARATOR = ","

/**
 * Every setting of [SETTINGS_FIELDS], by its name. What is not set is left out. An empty value is written, so that
 * what was cleared is told apart from what a file does not hold.
 */
fun settingsValues(settings: AppSettings): Map<String, String> {
    val preferences = mutablePreferencesOf()
    SETTINGS_FIELDS.forEach { it.writeAlways(settings, preferences) }
    return preferences
        .asMap()
        .mapKeys { it.key.name }
        .mapValues { (_, value) -> if (value is Set<*>) value.joinToString(LIST_SEPARATOR) else value.toString() }
}

/**
 * The settings a file holds: a default for whatever it leaves out, and for a name or value this version does not
 * know.
 */
fun settingsOf(values: Map<String, String>): AppSettings {
    // A field takes only a value of its own type, so each is offered every type the text can be read as.
    val readings: List<(String) -> Any?> =
        listOf(
            { it },
            { it.toBooleanStrictOrNull() },
            { it.toIntOrNull() },
            { it.toLongOrNull() },
            { it.split(LIST_SEPARATOR).filter(String::isNotEmpty).toSet() },
        )
    return readings.fold(AppSettings()) { settings, reading ->
        val preferences = mutablePreferencesOf()
        values.forEach { (name, value) -> preferences.put(name, reading(value)) }
        SETTINGS_FIELDS.read(settings, preferences)
    }
}

private fun MutablePreferences.put(
    name: String,
    value: Any?,
) {
    when (value) {
        is String -> this[stringPreferencesKey(name)] = value
        is Boolean -> this[booleanPreferencesKey(name)] = value
        is Int -> this[intPreferencesKey(name)] = value
        is Long -> this[longPreferencesKey(name)] = value
        is Set<*> -> this[stringSetPreferencesKey(name)] = value.filterIsInstance<String>().toSet()
    }
}
