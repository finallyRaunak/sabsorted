// A disk that fails under the real file classes: the file or its folder is made so that Android's own calls fail.

package com.itoolverse.sabsorted.privacy

import java.io.File

/** Breaks what [call] needs for [file], if it is the call that is to fail; what is returned mends it. */
internal fun broken(
    trip: Trip,
    call: String,
    file: File,
): () -> Unit =
    when {
        !trip.fires() -> {
            ({})
        }

        call == "read" && file.isFile -> {
            file.setReadable(false)
            ({ file.setReadable(true) })
        }

        call == "write" && file.isFile -> {
            file.setWritable(false)
            ({ file.setWritable(true) })
        }

        // A folder where the file would be.
        call == "write" -> {
            file.mkdirs()
            ({ if (file.isDirectory) file.delete() })
        }

        else -> {
            val folder = file.parentFile!!
            folder.setWritable(false)
            ({ folder.setWritable(true) })
        }
    }
