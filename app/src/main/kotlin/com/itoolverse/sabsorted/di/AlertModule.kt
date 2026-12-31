package com.itoolverse.sabsorted.di

import android.content.Context
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.DerivedCodeRows
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.StoredSeenMarks
import com.itoolverse.sabsorted.messaging.send.AndroidSmsPort
import com.itoolverse.sabsorted.messaging.send.FailedSends
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.SmsPort
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import java.util.Optional
import javax.inject.Singleton

/** The alerts. As [ReceiveModule], it opens no database: what needs one is lazy and asked for on another thread. */
@Module
@InstallIn(SingletonComponent::class)
object AlertModule {
    @Provides
    @Singleton
    fun memory() = AlertMemory()

    @Provides
    @Singleton
    fun smsPort(
        @ApplicationContext context: Context,
        wrapper: Optional<PartsWrapper>,
    ): SmsPort = wrapper.around<SmsPort>(AndroidSmsPort(context))

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the alerts read.
    fun alertSet(
        @ApplicationContext context: Context,
        state: AlertStateFile,
        store: ReceiveStore,
        pictures: PictureStore,
        held: HeldFiles,
        memory: AlertMemory,
        reduced: ReducedState,
        port: SmsPort,
        sender: Lazy<Sender>,
        databases: Lazy<DatabaseAccess>,
        failed: Lazy<FailedSends>,
        app: CoroutineScope,
        wrapper: Optional<PartsWrapper>,
    ) = AlertSet(
        context = context,
        state = state,
        marks = StoredSeenMarks(store, held, pictures::setSeen),
        memory = memory,
        isReduced = { reduced.isOn },
        sims = port::sims,
        questions =
            AlertQuestions(
                simFor = { sender.get().simFor(it) },
                setCodeAlerted = { DerivedCodeRows(databases.get()).setAlerted(it.ref, it.arrivedMs) },
                isSendSure = { failed.get().isSendSure(it) },
                unsentCount = { failed.get().count() },
            ),
        scope = app,
        wrapper = wrapper,
    )

    @Provides
    fun alerts(set: AlertSet): MessageAlerts = set.all
}
