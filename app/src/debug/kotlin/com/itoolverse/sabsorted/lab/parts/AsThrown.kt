// A Proxy hands on a checked exception wrapped. The parts of which the app tells one apart, a file that is not
// there above all, get it as Android threw it, or a debug build would behave unlike the released one.

package com.itoolverse.sabsorted.lab.parts

import com.itoolverse.sabsorted.backup.run.BackupPlaces
import com.itoolverse.sabsorted.data.store.ContentPart
import com.itoolverse.sabsorted.data.store.ContentStore
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.UndeclaredThrowableException

@Suppress("SwallowedException") // Nothing is lost: what it wraps is thrown.
private fun <R> unwrapping(call: () -> R): R =
    try {
        call()
    } catch (wrapped: UndeclaredThrowableException) {
        throw wrapped.cause ?: wrapped
    }

private class ThrowingPlaces(
    private val counted: BackupPlaces,
) : BackupPlaces by counted {
    override fun write(uri: String): OutputStream? = unwrapping { counted.write(uri) }

    override fun open(uri: String): InputStream? = unwrapping { counted.open(uri) }
}

private class ThrowingContent(
    private val counted: ContentStore,
) : ContentStore by counted {
    override fun open(part: ContentPart): InputStream? = unwrapping { counted.open(part) }
}

/** [counted], which stands round a part of [type], made to throw as the part does. */
internal fun <T : Any> asThrown(
    type: Class<T>,
    counted: Any,
): T =
    type.cast(
        when (counted) {
            is BackupPlaces -> ThrowingPlaces(counted)
            is ContentStore -> ThrowingContent(counted)
            else -> counted
        },
    )!!
