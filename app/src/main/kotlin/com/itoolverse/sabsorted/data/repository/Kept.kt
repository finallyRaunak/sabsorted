// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * A value that is costly to read, shared by those who ask. It is kept only while the flow that announces its
 * changes is collected, and read again after anything was announced. Those who ask at once get one read.
 */
internal class Kept<T : Any> {
    private class Held<T>(
        val value: T,
        val key: Any?,
        val signal: Int,
        val read: Int,
    )

    private val lock = Mutex()
    private val signals = AtomicInteger()
    private val watchers = AtomicInteger()
    private val reads = AtomicInteger()
    private var held: Held<T>? = null

    fun changed() {
        signals.incrementAndGet()
    }

    /** [changes], which mark the value as old while they are collected. */
    fun <S> watching(changes: Flow<S>): Flow<S> =
        changes
            .onStart {
                watchers.incrementAndGet()
                changed()
            }.onEach { changed() }
            .onCompletion {
                watchers.decrementAndGet()
                changed()
            }

    /** The value read with [key], or a new one by [read]. A null is not kept. */
    suspend fun get(
        key: Any?,
        read: suspend () -> T?,
    ): T? {
        val asked = reads.get()
        return lock.withLock {
            val old =
                held?.takeIf {
                    it.key == key && it.signal == signals.get() && (watchers.get() > 0 || it.read > asked)
                }
            old?.value ?: run {
                val signal = signals.get()
                read()?.also { held = Held(it, key, signal, reads.incrementAndGet()) }
            }
        }
    }
}
