package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendRow

/** The row of a picture message, as results move it. */
fun interface PictureBoxes {
    /** Puts the row of [send] in the box its state asks for. False when that is still to be done. */
    suspend fun isInItsBox(send: SendRow): Boolean
}
