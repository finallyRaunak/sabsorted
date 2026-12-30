package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executor
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val ALGORITHM = "HmacSHA256"
private const val KEY_BYTES = 32
private const val NAME_BYTES = 12

/** The name of a chat's notification group. Other apps can read it, so it must not lead back to a number. */
fun interface ChatGroups {
    fun of(chatKey: String): String
}

/**
 * A keyed hash, with a random key of this install. If the key cannot be kept, one for this process serves:
 * a chat then gets a second group after a restart. The first name is asked for where an alert is posted: that
 * reads the key once, and a new key is written through [later], not by the caller.
 */
class KeyedChatGroups(
    private val path: File,
    private val files: SafeFiles = SafeFiles(),
    private val later: Executor = Executor { Thread(it).start() },
) : ChatGroups {
    private val key by lazy { SecretKeySpec(stored() ?: made(), ALGORITHM) }

    override fun of(chatKey: String): String {
        val mac = Mac.getInstance(ALGORITHM).apply { init(key) }
        val bytes = mac.doFinal(chatKey.toByteArray()).copyOf(NAME_BYTES)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun stored(): ByteArray? =
        runCatching { Base64.getDecoder().decode(path.readText()).takeIf { it.size == KEY_BYTES } }.getOrNull()

    private fun made(): ByteArray =
        ByteArray(KEY_BYTES).also { bytes ->
            SecureRandom().nextBytes(bytes)
            val text = Base64.getEncoder().encodeToString(bytes)
            runCatching { later.execute { runCatching { files.replace(path, text) } } }
        }
}
