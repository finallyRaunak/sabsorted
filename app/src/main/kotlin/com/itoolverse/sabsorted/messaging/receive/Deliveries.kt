// Which deliveries this process saved or held, for the second announcement of the same message.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val MOST = 100
private const val FIRST_SIZE = 16
private const val LOAD = 0.75f
private const val KEY_BYTES = 32
private const val HASH = "HmacSHA256"

/**
 * In memory only, and no text: a message is known by a hash of its sender, text, sent time and SIM under a key
 * that this process made up, or of its raw parts when none can be read. The [most] latest are remembered; one
 * that is forgotten is looked up like any other.
 */
class Deliveries(
    private val most: Int = MOST,
) {
    private class Seen {
        var kept = 0
        val lastCopies = ArrayDeque<List<AlertKey.LastCopy>>()
    }

    private val secret = SecretKeySpec(ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }, HASH)

    // In the order of use: the one added to or asked for longest ago goes first.
    private val seen =
        object : LinkedHashMap<String, Seen>(FIRST_SIZE, LOAD, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>) = size > most
        }

    /** [sms] is null when no part of [raw] can be read. The time of arrival is no part of the key. */
    fun keyOf(
        raw: IncomingSms,
        sms: NewSms?,
    ): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeBoolean(sms != null)
            if (sms == null) {
                out.writeUTF(raw.subId.toString())
                raw.pdus.forEach {
                    out.writeInt(it.size)
                    out.write(it)
                }
            } else {
                out.writeUTF("${sms.subId} ${sms.sentAtMs} ${sms.sender?.length}")
                out.writeChars(sms.sender.orEmpty())
                out.writeChars(sms.body)
            }
        }
        val hash = Mac.getInstance(HASH).apply { init(secret) }.doFinal(bytes.toByteArray())
        return Base64.getEncoder().encodeToString(hash)
    }

    /** A delivery was saved or held. Two equal messages are two. */
    @Synchronized
    fun add(key: String) {
        entry(key).kept++
    }

    /** True when a delivery of this message was saved or held, which this then uses up. */
    @Synchronized
    fun take(key: String): Boolean {
        val found = seen[key]?.takeIf { it.kept > 0 } ?: return false
        found.kept--
        return true
    }

    /** A delivery could be kept nowhere, and [lastCopy] is all that shows of it. */
    @Synchronized
    fun lost(
        key: String,
        lastCopy: List<AlertKey.LastCopy>,
    ) {
        if (lastCopy.isNotEmpty()) entry(key).lastCopies.addLast(lastCopy)
    }

    /** The last copy of a delivery of this message that was lost, given once. Empty when there is none. */
    @Synchronized
    fun lastCopyOf(key: String): List<AlertKey.LastCopy> = seen[key]?.lastCopies?.removeFirstOrNull().orEmpty()

    private fun entry(key: String) = seen.getOrPut(key) { Seen() }

    companion object {
        /** The one for every message of this process. */
        val process = Deliveries()
    }
}
