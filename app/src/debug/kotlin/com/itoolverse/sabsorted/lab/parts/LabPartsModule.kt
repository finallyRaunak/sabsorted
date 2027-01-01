package com.itoolverse.sabsorted.lab.parts

import android.content.Context
import android.os.Process
import com.itoolverse.sabsorted.di.PartsWrapper
import com.itoolverse.sabsorted.lab.isLabEmulator
import com.itoolverse.sabsorted.lab.labDirectory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

internal fun partsDirectory(context: Context) = File(labDirectory(context), "parts")

/** A debug build on a phone has the parts as they are: a plan is followed on an emulator alone. */
private object AsTheyAre : PartsWrapper {
    override fun <T : Any> wrapped(
        type: Class<T>,
        part: T,
    ): T = part
}

@Module
@InstallIn(SingletonComponent::class)
object LabPartsModule {
    @Provides
    @Singleton
    fun wrapper(
        @ApplicationContext context: Context,
    ): PartsWrapper =
        if (!isLabEmulator()) {
            AsTheyAre
        } else {
            CountingWrapper(partsDirectory(context), kill = { Process.killProcess(Process.myPid()) })
        }
}
