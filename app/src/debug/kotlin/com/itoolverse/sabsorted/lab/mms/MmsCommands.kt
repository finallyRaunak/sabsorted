// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import androidx.core.graphics.createBitmap
import com.itoolverse.sabsorted.lab.KillKind
import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabRole
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.isLabEmulator
import com.itoolverse.sabsorted.lab.labFlags
import com.itoolverse.sabsorted.lab.send.MADE_UP_NUMBER
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

private const val TEXT = "This is a made-up picture message."
private const val PICTURE_SIZE = 64
private const val TYPE_UNIT = 10L
private const val PNG_QUALITY = 100

/** The id of the RESULT record that ends mms-state, mms-recover and mms-reset. */
private const val STATE_END = 0L
private const val RECOVER_END = 1L
private const val RESET_END = 2L

private class MmsCommand(
    override val name: String,
    private val action: (Context, Bundle, LabLog) -> Unit,
) : LabCommand {
    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) = action(context, args, log)
}

@Suppress("UnusedParameter")
private fun arm(
    context: Context,
    args: Bundle,
    log: LabLog,
) = labFlags(context).arm(KillPoint.valueOf(args.getString("point").orEmpty()), KillKind.PROCESS)

@Suppress("UnusedParameter")
private fun reset(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val store = AndroidMmsStore(context)
    store.deleteAll()
    pictureDirectory(context).deleteRecursively()
    // How many rows are left: anything but 0 means the reset did not work.
    log.add(LabArea.MMS, LabStep.RESULT, RESET_END, store.rows()?.size?.toLong() ?: -1)
}

/**
 * Reads the store and changes nothing. For each row: FOUND (type * 10 + box), and for a fetched
 * message VERIFIED (parts), OPENED (bytes in them) and COMMITTED (people it was also sent to).
 * Last RESULT, with the number of rows.
 */
@Suppress("UnusedParameter")
private fun state(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val rows = AndroidMmsStore(context).rows() ?: return log.add(LabArea.MMS, LabStep.ERROR, STATE_END)
    rows.forEach {
        log.add(LabArea.MMS, LabStep.FOUND, it.id, it.type * TYPE_UNIT + it.box)
        if (it.type == MessageType.RETRIEVED) {
            log.add(LabArea.MMS, LabStep.VERIFIED, it.id, it.parts.toLong())
            log.add(LabArea.MMS, LabStep.OPENED, it.id, it.bytes)
            log.add(LabArea.MMS, LabStep.COMMITTED, it.id, it.people.toLong())
        }
    }
    log.add(LabArea.MMS, LabStep.RESULT, STATE_END, rows.size.toLong())
}

/** With the extra `fetch`, also asks again for what still waits. */
private fun recover(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    pictureMessages(context).recover(args.getBoolean("fetch"))
    log.add(LabArea.MMS, LabStep.RESULT, RECOVER_END)
}

/** A small picture, drawn here. */
private fun picture(): ByteArray {
    val bitmap = createBitmap(PICTURE_SIZE, PICTURE_SIZE, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).drawColor(Color.BLUE)
    val bytes = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, bytes)
    bitmap.recycle()
    return bytes.toByteArray()
}

/**
 * Sends one text and picture to the made-up numbers of `numbers`, through the server at `url`.
 * Once: nothing here sends it again, whatever becomes of it.
 */
private fun send(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val numbers = args.getString("numbers").orEmpty().split(',')
    check(isLabEmulator() && LabRole(context).isHeld() && numbers.all(MADE_UP_NUMBER::matches))
    val id = System.currentTimeMillis()
    val file = File(pictureDirectory(context).apply { mkdirs() }, "send-$id.pdu")
    FileOutputStream(file).use {
        it.write(writeSendRequest("lab-$id", numbers, TEXT, picture()))
        it.fd.sync()
    }
    val uri = shared(context, file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val done = answer(context, ACTION_SENT, "lab-mms:send/$id")
    log.add(LabArea.MMS, LabStep.HANDED_OVER, id)
    mmsManager(context, -1).sendMultimediaMessage(context, uri, args.getString("url"), null, done)
}

val mmsCommands: List<LabCommand> =
    listOf(
        MmsCommand("mms-arm", ::arm),
        MmsCommand("mms-reset", ::reset),
        MmsCommand("mms-state", ::state),
        MmsCommand("mms-recover", ::recover),
        MmsCommand("mms-send", ::send),
    )
