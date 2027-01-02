// How one value of a state class is kept in a preferences file. A key or value that no field reads is left
// in the file as it is.
@file:Suppress("TooManyFunctions") // One for each type of value.

package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

/** [decode] gives null for a value it does not know, and the state then keeps its default. */
internal class PreferenceField<S, T>(
    private val name: String,
    private val get: S.() -> T,
    private val put: S.(T) -> S,
    private val decode: (Any) -> T?,
    private val encode: MutablePreferences.(String, T) -> Unit,
) {
    fun read(
        state: S,
        stored: Map<String, Any>,
    ): S = stored[name]?.let(decode)?.let { state.put(it) } ?: state

    /** Writes the value, changed or not, as a copy of the settings needs. */
    fun writeAlways(
        state: S,
        preferences: MutablePreferences,
    ) = preferences.encode(name, state.get())

    /** Writes only a value that was changed, so an unknown one stays until the person replaces it. */
    fun write(
        before: S,
        after: S,
        preferences: MutablePreferences,
    ) {
        val value = after.get()
        if (before.get() != value) preferences.encode(name, value)
    }
}

internal fun <S> List<PreferenceField<S, *>>.read(
    defaults: S,
    preferences: Preferences,
): S {
    val stored = preferences.asMap().mapKeys { it.key.name }
    return fold(defaults) { state, field -> field.read(state, stored) }
}

internal fun <S> booleanField(
    name: String,
    get: S.() -> Boolean,
    put: S.(Boolean) -> S,
) = PreferenceField(name, get, put, { it as? Boolean }) { key, value -> this[booleanPreferencesKey(key)] = value }

internal fun <S> optionalBooleanField(
    name: String,
    get: S.() -> Boolean?,
    put: S.(Boolean?) -> S,
) = PreferenceField(name, get, put, { it as? Boolean }) { key, value ->
    val preference = booleanPreferencesKey(key)
    if (value == null) remove(preference) else this[preference] = value
}

internal inline fun <S, reified E : Enum<E>> enumField(
    name: String,
    noinline get: S.() -> E,
    noinline put: S.(E) -> S,
) = PreferenceField(name, get, put, { enumNamed<E>(it) }) { key, value ->
    this[stringPreferencesKey(key)] = value.name
}

internal inline fun <S, reified E : Enum<E>> optionalEnumField(
    name: String,
    noinline get: S.() -> E?,
    noinline put: S.(E?) -> S,
) = PreferenceField(name, get, put, { enumNamed<E>(it) }) { key, value ->
    val preference = stringPreferencesKey(key)
    if (value == null) remove(preference) else this[preference] = value.name
}

internal fun <S> optionalIntField(
    name: String,
    get: S.() -> Int?,
    put: S.(Int?) -> S,
) = PreferenceField(name, get, put, { it as? Int }) { key, value ->
    val preference = intPreferencesKey(key)
    if (value == null) remove(preference) else this[preference] = value
}

internal fun <S> longField(
    name: String,
    get: S.() -> Long,
    put: S.(Long) -> S,
) = PreferenceField(name, get, put, { it as? Long }) { key, value -> this[longPreferencesKey(key)] = value }

internal fun <S> optionalLongField(
    name: String,
    get: S.() -> Long?,
    put: S.(Long?) -> S,
) = PreferenceField(name, get, put, { it as? Long }) { key, value ->
    val preference = longPreferencesKey(key)
    if (value == null) remove(preference) else this[preference] = value
}

internal fun <S, T> stringField(
    name: String,
    get: S.() -> T,
    put: S.(T) -> S,
    decode: (String) -> T?,
    encode: (T) -> String,
) = PreferenceField(name, get, put, { (it as? String)?.let(decode) }) { key, value ->
    this[stringPreferencesKey(key)] = encode(value)
}

internal fun <S, T> stringSetField(
    name: String,
    get: S.() -> T,
    put: S.(T) -> S,
    decode: (Set<String>) -> T?,
    /** Also given what is stored now, so that entries it cannot read can be kept. */
    encode: (T, Set<String>) -> Set<String>,
) = PreferenceField(name, get, put, { stored -> asStrings(stored)?.let(decode) }) { key, value ->
    val preference = stringSetPreferencesKey(key)
    this[preference] = encode(value, asStrings(asMap()[preference]).orEmpty())
}

internal inline fun <reified E : Enum<E>> enumNamed(stored: Any?): E? =
    enumValues<E>().firstOrNull {
        it.name == stored
    }

private fun asStrings(stored: Any?): Set<String>? = (stored as? Set<*>)?.filterIsInstance<String>()?.toSet()
