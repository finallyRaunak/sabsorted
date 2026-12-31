// `msg-send`, `msg-picture`, `msg-retry`, `msg-fetch`, `msg-undo` and `msg-sims`: what a person's tap would do,
// asked by a script through the app's own instances, as there is no screen for it yet. Each writes `<command>.json`.

package com.itoolverse.sabsorted.lab.parts

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import com.itoolverse.sabsorted.SabSortedApplication
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.UndoTime
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.data.json
import com.itoolverse.sabsorted.lab.data.writeAtOnce
import com.itoolverse.sabsorted.messaging.mms.Picked
import com.itoolverse.sabsorted.messaging.mms.PictureAttachments
import com.itoolverse.sabsorted.messaging.mms.PictureStart
import com.itoolverse.sabsorted.messaging.send.DraftKeys
import com.itoolverse.sabsorted.messaging.send.SmsPort
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.random.Random

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface SendEntryPoint {
    fun keys(): DraftKeys

    fun port(): SmsPort

    fun attachments(): PictureAttachments

    fun settings(): SettingsRepository
}

private const val SIDE = 320
private const val QUALITY = 90
private const val OPAQUE = 0xFF
private const val ALPHA_AT = 24

/** A picture of noise, so that it has a size. */
private fun madeUpPicture(): Picked {
    val pixels = IntArray(SIDE * SIDE) { Random.nextInt() or (OPAQUE shl ALPHA_AT) }
    val bitmap = Bitmap.createBitmap(pixels, SIDE, SIDE, Bitmap.Config.ARGB_8888)
    val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
    return object : Picked {
        override val type = "image/jpeg"
        override val name = "made-up.jpg"

        override fun open() = bytes.inputStream()
    }
}

/** A chat with the draft saved and shown, as before a tap on Send. */
private class Ready(
    val chatKey: String,
    val recipients: List<String>,
    val subId: Int,
)

private class Tools(
    context: Context,
) {
    val app = context.applicationContext as SabSortedApplication

    /** There once the text is saved as a draft: before that there is no message that could be lost. */
    val typed = partsAnswer(context, "msg-typed")
    val entry = EntryPointAccessors.fromApplication(app, SendEntryPoint::class.java)
    val sender = app.sender.get()

    /** The SIM named by the script, else the one Android sends SMS with, else the first. */
    fun sim(args: Bundle): Int =
        args
            .getInt("sub", -1)
            .takeIf { it >= 0 }
            ?: entry.port().defaultSmsSim()
            ?: checkNotNull(entry.port().sims()?.firstOrNull()) { "no sim" }.subId

    suspend fun ready(args: Bundle): Ready {
        val to = args.getString("to").orEmpty().split(';')
        val sub = sim(args)
        val keys = entry.keys()
        val chatKey =
            checkNotNull(if (to.size == 1) keys.chatKey(to.single(), sub) else keys.chatKeyOn(to, sub)) { "no key" }
        return Ready(chatKey, to, sub)
    }

    suspend fun type(
        ready: Ready,
        text: String,
    ) {
        check(sender.drafts.appendFromOutside(ready.chatKey, ready.recipients, text, UUID.randomUUID().toString()))
        writeAtOnce(typed, json(mapOf("typed" to true)))
    }
}

private fun command(
    name: String,
    work: suspend Tools.(Bundle) -> Map<String, Any?>,
) = object : LabCommand {
    override val name = name

    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) {
        val answer = partsAnswer(context, name).apply { delete() }
        // The class alone of what was thrown: its message could quote content.
        val result =
            runCatching { runBlocking { Tools(context).work(args) } }
                .getOrElse { mapOf("thrown" to it.javaClass.simpleName) }
        writeAtOnce(answer, json(result))
    }
}

private suspend fun Tools.send(args: Bundle): Map<String, Any?> {
    val tappedLeaves = sender.leaves()
    val ready = ready(args)
    type(ready, args.getString("text").orEmpty())
    val shown = checkNotNull(sender.drafts.open(ready.chatKey))
    val tappedAt = sender.drafts.boxRead()
    val start = sender.fromBox(ready.chatKey, ready.recipients, ready.subId, shown.seen, tappedAt, tappedLeaves)
    return mapOf("end" to start.javaClass.simpleName)
}

private suspend fun Tools.picture(args: Bundle): Map<String, Any?> {
    val tappedLeaves = sender.leaves()
    val ready = ready(args)
    val attached =
        entry.attachments().attach(ready.chatKey, ready.recipients, madeUpPicture(), ready.subId, emptySet())
    type(ready, args.getString("text").orEmpty())
    val shown = checkNotNull(sender.drafts.open(ready.chatKey))
    val start =
        app.pictureSender.get().fromBox(
            ready.chatKey,
            ready.recipients,
            ready.subId,
            shown.seen,
            sender.drafts.boxRead(),
            tappedLeaves,
            asGroup = ready.recipients.size > 1,
            isListConfirmed = true,
        )
    // The class of the reason alone: it could hold content.
    val why = (start as? PictureStart.Refused)?.reason?.javaClass?.simpleName
    return mapOf("attached" to attached.javaClass.simpleName, "end" to start.javaClass.simpleName, "why" to why)
}

/** `send` and `attempt` as `msg-list` shows them, `picture` for a picture message. */
private suspend fun Tools.retry(args: Bundle): Map<String, Any?> {
    val id = args.getString("send").orEmpty().toLong()
    val attempt = args.getInt("attempt")
    return if (args.getBoolean("picture")) {
        mapOf(
            "end" to
                app.pictureSender
                    .get()
                    .retry(id, null, attempt)
                    .javaClass.simpleName,
        )
    } else {
        mapOf("handed" to sender.retry(id, null, attempt))
    }
}

private suspend fun Tools.fetch(args: Bundle): Map<String, Any?> {
    app.downloader.get().fetch(MessageRef(MessageKind.MMS, args.getInt("id").toLong()), byPerson = true)
    return mapOf("asked" to true)
}

private suspend fun Tools.undo(args: Bundle): Map<String, Any?> {
    val time = UndoTime.entries.first { it.seconds == args.getInt("seconds") }
    entry.settings().update { it.copy(undoTime = time) }
    return mapOf("seconds" to time.seconds)
}

internal val sendCommands: List<LabCommand> =
    listOf(
        command("msg-send") { send(it) },
        command("msg-picture") { picture(it) },
        command("msg-retry") { retry(it) },
        command("msg-fetch") { fetch(it) },
        command("msg-undo") { undo(it) },
        command("msg-sims") { _ ->
            mapOf("sims" to entry.port().sims()?.map { it.subId }, "default" to entry.port().defaultSmsSim())
        },
    )
