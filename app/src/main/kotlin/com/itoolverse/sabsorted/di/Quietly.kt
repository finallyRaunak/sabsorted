package com.itoolverse.sabsorted.di

import kotlinx.coroutines.CancellationException

/**
 * [work], or [otherwise] when it fails. For what runs in the app's scope, where an exception that nobody catches
 * ends the process. It is dropped, as it may quote a message.
 */
@Suppress("TooGenericExceptionCaught", "SwallowedException")
internal suspend fun <T> quietly(
    otherwise: T,
    work: suspend () -> T,
): T =
    try {
        work()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        otherwise
    }
