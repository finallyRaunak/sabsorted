package com.itoolverse.sabsorted.di

import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.Optional

/**
 * Stands between the app and the parts through which it reaches Android. Only debug builds have one, to end the
 * process at a chosen call; a release build has none and uses the parts as they are.
 */
interface PartsWrapper {
    /** [type] is an interface. */
    fun <T : Any> wrapped(
        type: Class<T>,
        part: T,
    ): T
}

@Module
@InstallIn(SingletonComponent::class)
interface PartsWrapperModule {
    @BindsOptionalOf
    fun wrapper(): PartsWrapper
}

internal inline fun <reified T : Any> Optional<PartsWrapper>.around(part: T): T =
    if (isPresent) get().wrapped(T::class.java, part) else part
