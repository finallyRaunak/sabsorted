// Sending, answers from outside the app and picture messages, as SendModule and PictureModule build them.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.settings.GroupSending
import com.itoolverse.sabsorted.data.store.AndroidFetchedStore
import com.itoolverse.sabsorted.data.store.AndroidPictureSendStore
import com.itoolverse.sabsorted.data.store.AndroidSendStore
import com.itoolverse.sabsorted.data.store.FetchedStore
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.messaging.alert.AlertActions
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.ReadAction
import com.itoolverse.sabsorted.messaging.alert.ReplyAction
import com.itoolverse.sabsorted.messaging.mms.AllPictures
import com.itoolverse.sabsorted.messaging.mms.DownloadChoices
import com.itoolverse.sabsorted.messaging.mms.DownloadParts
import com.itoolverse.sabsorted.messaging.mms.Downloader
import com.itoolverse.sabsorted.messaging.mms.FakeCodec
import com.itoolverse.sabsorted.messaging.mms.FolderMmsFiles
import com.itoolverse.sabsorted.messaging.mms.MmsPort
import com.itoolverse.sabsorted.messaging.mms.PictureAttachments
import com.itoolverse.sabsorted.messaging.mms.PictureChoices
import com.itoolverse.sabsorted.messaging.mms.PictureCompose
import com.itoolverse.sabsorted.messaging.mms.PictureLimits
import com.itoolverse.sabsorted.messaging.mms.PictureRows
import com.itoolverse.sabsorted.messaging.mms.PictureSendParts
import com.itoolverse.sabsorted.messaging.mms.PictureSender
import com.itoolverse.sabsorted.messaging.mms.SendFiles
import com.itoolverse.sabsorted.messaging.mms.Shrinker
import com.itoolverse.sabsorted.messaging.send.AlertReplyNotices
import com.itoolverse.sabsorted.messaging.send.DraftNotes
import com.itoolverse.sabsorted.messaging.send.FailedSends
import com.itoolverse.sabsorted.messaging.send.NumberDraftKeys
import com.itoolverse.sabsorted.messaging.send.OpenReplies
import com.itoolverse.sabsorted.messaging.send.QuickReply
import com.itoolverse.sabsorted.messaging.send.ReplyJournal
import com.itoolverse.sabsorted.messaging.send.ReplyNotices
import com.itoolverse.sabsorted.messaging.send.ResultBook
import com.itoolverse.sabsorted.messaging.send.ResultWait
import com.itoolverse.sabsorted.messaging.send.SendChoices
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.SmsPort
import com.itoolverse.sabsorted.messaging.send.UndoTimer
import com.itoolverse.sabsorted.removal.BeingDeleted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File

private const val SECOND_MS = 1_000L

internal class SendSide(
    private val phone: Phone,
    private val data: DataParts,
    private val receive: ReceiveSide,
    app: CoroutineScope,
) {
    private val databases = data.databases
    private val alerts = receive.alerts
    private val lock = Mutex()
    private val smsPort = phone.pointed<SmsPort>(phone.radio)
    private val sendStore =
        phone.pointed<SendStore>(AndroidSendStore(SmsColumns(phone), phone.access))
    val failed =
        FailedSends(databases, alerts, phone.folder, phone.files, clock = { phone.now })
    private val pictureSendStore =
        phone.pointed<PictureSendStore>(AndroidPictureSendStore(phone.access, phone.fetched))
    private val sendFiles = SendFiles(File(phone.folder, "send"))
    private val pictureRows = PictureRows(pictureSendStore, databases, sendFiles)
    val results =
        ResultBook(
            databases = databases,
            store = sendStore,
            messages = data.store,
            bootCount = smsPort::bootCount,
            elapsedMs = smsPort::elapsedMs,
            uptimeMs = smsPort::uptimeMs,
            wait = ResultWait(phone.work) { it.run() },
            clock = { phone.now },
            io = Dispatchers.Unconfined,
            lock = lock,
            pictures = pictureRows,
            failures = failed,
        )
    private val notes = DraftNotes(phone.folder, phone.files)
    private val keys =
        NumberDraftKeys(
            formatter = phone.facts,
            simCountries = {
                smsPort
                    .sims()
                    .orEmpty()
                    .mapNotNull { sim -> data.countries.ofSim(sim.subId)?.let { sim.subId to it } }
                    .toMap()
            },
            ownNumbers = data.numbers::now,
        )
    private val timer =
        UndoTimer { delayMs, work ->
            app.launch {
                delay(delayMs)
                work()
            }
        }
    val sender =
        Sender(
            databases = databases,
            store = sendStore,
            messages = data.store,
            port = smsPort,
            access = phone.access,
            results = results,
            choices = {
                phone.settings.settings.first().let {
                    SendChoices(it.undoTime.seconds * SECOND_MS, it.deliveryReports, it.newChatSim)
                }
            },
            timer = timer,
            clock = { phone.now },
            io = Dispatchers.Unconfined,
            notes = notes,
            draftKeys = keys,
            lock = lock,
        )
    private val journal = ReplyJournal(phone.folder, notes, phone.files, clock = { phone.now })

    private val notices: ReplyNotices =
        AlertReplyNotices(failed) { chatKey ->
            phone.toldLost += chatKey
            alerts.problem(AlertKey.Problem(ProblemKind.REPLY_LOST, ++phone.problems), chatKey)
        }
    val quickReply =
        QuickReply(sender.replies, smsPort::sims, keys, journal, notices, isReduced = {
            receive.reduced.isOn
        })
    private val read = ReadAction(data.store, phone.access)
    val replyAction =
        ReplyAction(
            replies = sender.replies,
            messages = data.store,
            sims = smsPort::sims,
            simFor = sender::simFor,
            keys = keys,
            taken = journal,
            open = OpenReplies(phone.folder, phone.files, clock = { phone.now }),
            keepDraft = sender.drafts::appendFromOutside,
            isHandedIn = sender.drafts::hasTaken,
            notices = notices,
            read = read,
            settling = receive.settling,
            refresh = {},
            privacy = { receive.state.read()?.privacy },
            isReduced = { receive.reduced.isOn },
        )
    val actions = AlertActions(receive.settling, receive.copy::button, read, replyAction::reply)

    private suspend fun pictureChoices() =
        phone.settings.settings.first().let {
            PictureChoices(
                it.undoTime.seconds * SECOND_MS,
                it.groupSending == GroupSending.GROUP_MESSAGE,
                it.pictureSizeLimitKb,
            )
        }

    private val composer = PictureCompose(sendFiles, Shrinker(FakeCodec()))
    val pictureSender =
        PictureSender(
            PictureSendParts(
                databases = databases,
                sender = sender,
                store = pictureSendStore,
                files = sendFiles,
                composer = composer,
                port = smsPort,
                sendPort = phone.pictureSendPort,
                limits = { PictureLimits() },
                access = phone.access,
                results = results,
                choices = { pictureChoices() },
                ownNumbers = { mapOf(1 to OWN) },
                timer = timer,
                formatter = phone.facts,
                clock = { phone.now },
                io = Dispatchers.Unconfined,
            ),
        )
    val attachments =
        PictureAttachments(
            databases = databases,
            sender = sender,
            files = sendFiles,
            composer = composer,
            limits = { PictureLimits() },
            choices = { pictureChoices() },
            clock = { phone.now },
            io = Dispatchers.Unconfined,
        )
    val downloader =
        Downloader(
            DownloadParts(
                databases = databases,
                store = phone.pointed<FetchedStore>(AndroidFetchedStore(phone.access, phone.fetched)),
                pictures = receive.pictures,
                messages = data.store,
                port = phone.pointed<MmsPort>(phone.mms),
                files = FolderMmsFiles(File(phone.folder, "mms").apply { mkdirs() }),
                access = phone.access,
                receiving = receive,
                choices = {
                    phone.settings.settings
                        .first()
                        .let { DownloadChoices(it.downloadPictures, it.downloadWhileRoaming) }
                },
                writerLock = data.writerLock,
                isBeingDeleted = { BeingDeleted(databases, data.store, data.numbers::now).at(MessageKind.MMS, it) },
                ownNumbers = data.numbers::now,
                work = phone.work,
                clock = { phone.now },
                stored = { ref ->
                    runCatching { data.catchUp.run() }
                    runCatching { data.sync.onMessageStored(ref) }
                },
                lock = Mutex(),
            ),
        )
    val pictures = AllPictures(pictureSender::recover, downloader)
}
