package com.itoolverse.sabsorted.di

import android.content.Context
import androidx.work.WorkManager
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.settings.GroupSending
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.SettingsUnavailable
import com.itoolverse.sabsorted.data.store.AndroidFetchedStore
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidPictureSendStore
import com.itoolverse.sabsorted.data.store.FetchedStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.ManagedWork
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.messaging.mms.AllPictures
import com.itoolverse.sabsorted.messaging.mms.AndroidCarrierLimits
import com.itoolverse.sabsorted.messaging.mms.AndroidMmsPort
import com.itoolverse.sabsorted.messaging.mms.AndroidPictureCodec
import com.itoolverse.sabsorted.messaging.mms.AndroidPictureSendPort
import com.itoolverse.sabsorted.messaging.mms.CarrierLimits
import com.itoolverse.sabsorted.messaging.mms.DownloadChoices
import com.itoolverse.sabsorted.messaging.mms.DownloadParts
import com.itoolverse.sabsorted.messaging.mms.Downloader
import com.itoolverse.sabsorted.messaging.mms.FolderMmsFiles
import com.itoolverse.sabsorted.messaging.mms.MmsPort
import com.itoolverse.sabsorted.messaging.mms.PictureAttachments
import com.itoolverse.sabsorted.messaging.mms.PictureChoices
import com.itoolverse.sabsorted.messaging.mms.PictureCompose
import com.itoolverse.sabsorted.messaging.mms.PictureRows
import com.itoolverse.sabsorted.messaging.mms.PictureSendParts
import com.itoolverse.sabsorted.messaging.mms.PictureSendPort
import com.itoolverse.sabsorted.messaging.mms.PictureSender
import com.itoolverse.sabsorted.messaging.mms.Pictures
import com.itoolverse.sabsorted.messaging.mms.SendFiles
import com.itoolverse.sabsorted.messaging.mms.Shrinker
import com.itoolverse.sabsorted.messaging.mms.mmsFolder
import com.itoolverse.sabsorted.messaging.mms.sendFolder
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.ReceiveParts
import com.itoolverse.sabsorted.messaging.send.ResultRecorder
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.SmsPort
import com.itoolverse.sabsorted.messaging.send.UndoTimer
import com.itoolverse.sabsorted.removal.BeingDeleted
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import java.util.Optional
import javax.inject.Singleton

private suspend fun SettingsRepository.forPictures() =
    settings.first().let {
        PictureChoices(it.undoTime.ms, it.groupSending == GroupSending.GROUP_MESSAGE, it.pictureSizeLimitKb)
    }

/** For a download. Without an answer it is not being deleted, as no message may be held up. */
internal fun beingDeleted(asked: BeingDeleted): suspend (Long) -> Boolean =
    { noticeId -> orNull { asked.at(MessageKind.MMS, noticeId) } == true }

/** Picture and group messages, both ways. One of each in the process. */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // One for each part.
object PictureModule {
    @Provides
    @Singleton
    fun sendFiles(
        @ApplicationContext context: Context,
    ) = SendFiles(sendFolder(context))

    @Provides
    @Singleton
    fun pictureSendStore(
        @ApplicationContext context: Context,
        access: SmsAccess,
        wrapper: Optional<PartsWrapper>,
    ): PictureSendStore = wrapper.around<PictureSendStore>(AndroidPictureSendStore(context, access))

    @Provides
    @Singleton
    fun pictureRows(
        store: PictureSendStore,
        databases: DatabaseAccess,
        files: SendFiles,
    ) = PictureRows(store, databases, files)

    @Provides
    @Singleton
    fun compose(files: SendFiles) = PictureCompose(files, Shrinker(AndroidPictureCodec()))

    @Provides
    @Singleton
    fun carrierLimits(
        @ApplicationContext context: Context,
    ): CarrierLimits = AndroidCarrierLimits(context)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun pictureSender(
        @ApplicationContext context: Context,
        databases: DatabaseAccess,
        sender: Sender,
        store: PictureSendStore,
        files: SendFiles,
        composer: PictureCompose,
        port: SmsPort,
        limits: CarrierLimits,
        phone: AndroidPhoneFacts,
        results: ResultRecorder,
        settings: SettingsRepository,
        timer: UndoTimer,
        wrapper: Optional<PartsWrapper>,
    ) = PictureSender(
        PictureSendParts(
            databases = databases,
            sender = sender,
            store = store,
            files = files,
            composer = composer,
            port = port,
            sendPort = wrapper.around<PictureSendPort>(AndroidPictureSendPort(context, sendFolder(context))),
            limits = limits,
            access = phone,
            results = results,
            choices = { settings.forPictures() },
            ownNumbers = phone::ownNumbers,
            timer = timer,
            formatter = phone,
            clock = System::currentTimeMillis,
            io = Dispatchers.IO,
        ),
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun attachments(
        databases: DatabaseAccess,
        sender: Sender,
        files: SendFiles,
        composer: PictureCompose,
        limits: CarrierLimits,
        settings: SettingsRepository,
    ) = PictureAttachments(
        databases = databases,
        sender = sender,
        files = files,
        composer = composer,
        limits = limits,
        choices = { settings.forPictures() },
        clock = System::currentTimeMillis,
        io = Dispatchers.IO,
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun downloader(
        memory: AlertMemory,
        @ApplicationContext context: Context,
        databases: DatabaseAccess,
        pictures: PictureStore,
        messages: MessageStore,
        access: SmsAccess,
        receiving: ReceiveParts,
        settings: SettingsRepository,
        writerLock: WriterLock,
        numbers: KnownNumbers,
        catchUp: Lazy<CatchUp>,
        sync: Lazy<MessageSync>,
        wrapper: Optional<PartsWrapper>,
    ) = Downloader(
        DownloadParts(
            databases = databases,
            store = wrapper.around<FetchedStore>(AndroidFetchedStore(context, access)),
            pictures = pictures,
            messages = messages,
            port = wrapper.around<MmsPort>(AndroidMmsPort(context)),
            files = FolderMmsFiles(mmsFolder(context)),
            access = access,
            receiving = receiving,
            choices = {
                try {
                    settings.settings.first().let { DownloadChoices(it.downloadPictures, it.downloadWhileRoaming) }
                } catch (ignored: SettingsUnavailable) {
                    null
                }
            },
            writerLock = writerLock,
            ownNumbers = numbers::now,
            heard = memory::of,
            isBeingDeleted = beingDeleted(BeingDeleted(databases, messages, numbers::now)),
            work = ManagedWork { WorkManager.getInstance(context) },
            // The person's notes went to the new message: they show once they are caught up with. What fails here
            // is done by the next sync, and must not keep the network from its answer.
            stored = { ref ->
                quietly(Unit) { catchUp.get().run() }
                quietly(Unit) { sync.get().onMessageStored(ref) }
            },
        ),
    )

    @Provides
    @Singleton
    fun pictures(
        sender: PictureSender,
        downloader: Downloader,
    ): Pictures = AllPictures(sender::recover, downloader)
}
