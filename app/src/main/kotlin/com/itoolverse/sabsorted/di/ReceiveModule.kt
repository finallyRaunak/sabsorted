package com.itoolverse.sabsorted.di

import android.content.Context
import android.os.SystemClock
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.AndroidReceiveStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.HeldAlertState
import com.itoolverse.sabsorted.messaging.alert.StoredAlertStateFile
import com.itoolverse.sabsorted.messaging.hand.EndSource
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.messaging.hand.ProcessEnd
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.mms.NoticeEntryPoint
import com.itoolverse.sabsorted.messaging.receive.AfterReceiveEntryPoint
import com.itoolverse.sabsorted.messaging.receive.AlertFloor
import com.itoolverse.sabsorted.messaging.receive.FileAlertFloor
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import com.itoolverse.sabsorted.parser.MessageSorter
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.Optional
import javax.inject.Singleton

/** What a receiver may ask for. Made of [ReceiveModule] and [AlertModule] alone. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppReceiveEntryPoint : NoticeEntryPoint

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppAfterReceiveEntryPoint : AfterReceiveEntryPoint

/**
 * What a received message goes through until it is safe and its alert is out. Nothing here opens a database or
 * settings, asks for contacts or starts WorkManager, and nothing may be added that does.
 */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // One for each part.
object ReceiveModule {
    @Provides
    fun processEnd(
        @ApplicationContext context: Context,
    ): ProcessEnd = (context as EndSource).processEnd

    @Provides
    fun inHand(end: ProcessEnd): InHand = end.inHand

    @Provides
    @Singleton
    fun reducedState(end: ProcessEnd) =
        ReducedState(
            record = end.record,
            clock = System::currentTimeMillis,
            appVersion = end.appVersion,
            bootCount = end::bootCount,
            elapsed = SystemClock::elapsedRealtime,
        )

    @Provides
    fun access(phone: AndroidPhoneFacts): SmsAccess = phone

    @Provides
    fun formatter(phone: AndroidPhoneFacts): NumberFormatter = phone

    @Provides
    @Singleton
    fun receiveStore(
        @ApplicationContext context: Context,
        access: SmsAccess,
        wrapper: Optional<PartsWrapper>,
    ): ReceiveStore = wrapper.around<ReceiveStore>(AndroidReceiveStore(context, access))

    @Provides
    @Singleton
    fun pictureStore(
        @ApplicationContext context: Context,
        access: SmsAccess,
        wrapper: Optional<PartsWrapper>,
    ): PictureStore = wrapper.around<PictureStore>(AndroidPictureStore(context, access))

    @Provides
    @Singleton
    fun reserve(
        @ApplicationContext context: Context,
    ) = ReserveFile(File(context.filesDir, "reserve"))

    @Provides
    @Singleton
    fun heldFiles(
        @ApplicationContext context: Context,
        reserve: ReserveFile,
        end: ProcessEnd,
        wrapper: Optional<PartsWrapper>,
    ): HeldFiles =
        wrapper.around<HeldFiles>(
            StoredHeldFiles(File(context.filesDir, "incoming_hold"), reserve, end.appVersion),
        )

    @Provides
    @Singleton
    fun alertFloor(
        @ApplicationContext context: Context,
        wrapper: Optional<PartsWrapper>,
    ): AlertFloor = wrapper.around<AlertFloor>(FileAlertFloor(File(context.filesDir, "alert_floor")))

    /** The one that all write through: it remembers what it has read. */
    @Provides
    @Singleton
    fun alertState(
        @ApplicationContext context: Context,
    ): AlertStateFile = HeldAlertState(StoredAlertStateFile(File(context.filesDir, "alert_state")))

    @Provides
    @Singleton
    fun sorter() = MessageSorter()
}
