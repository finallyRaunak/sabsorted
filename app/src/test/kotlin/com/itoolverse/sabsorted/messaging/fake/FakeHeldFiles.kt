package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.receive.HeldFile
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.HeldMessage

/** Held messages in memory, which a test keeps over a restart as a disk does. */
class FakeHeldFiles : HeldFiles {
    private val files = LinkedHashMap<String, HeldFile>()
    private val beside = mutableSetOf<String>()
    private var made = 0

    var isWhole = true
    var refuses = false

    override fun hold(message: HeldMessage): String? {
        if (refuses) return null
        val id = "held${++made}"
        files[id] = HeldFile(id, message, isTried = false, isAlerted = false, appVersion = 7)
        return id
    }

    override fun list() = files.values.toList()

    override fun isListWhole() = isWhole

    private fun mark(
        id: String,
        change: HeldFile.() -> HeldFile,
    ): Boolean {
        files[id] = files[id]?.change() ?: return false
        return true
    }

    private fun HeldFile.with(
        tried: Boolean = isTried,
        alerted: Boolean = isAlerted,
        stored: Boolean = isStored,
    ) = HeldFile(id, message, tried, alerted, appVersion, stored)

    override fun markTried(id: String) = mark(id) { with(tried = true) }

    override fun markStored(id: String) = mark(id) { with(stored = true) }

    override fun markAlerted(
        id: String,
        alerted: Boolean,
    ) = mark(id) { with(alerted = alerted) }

    override fun delete(id: String): Boolean {
        files.remove(id)
        return true
    }

    override fun keepBeside(
        ref: MessageRef,
        dateMs: Long,
        raw: HeldMessage,
    ) = beside.add("$ref $dateMs").let { true }

    override fun isPartMissing(
        ref: MessageRef,
        dateMs: Long,
    ) = "$ref $dateMs" in beside

    override fun deleteBeside(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean {
        beside.remove("$ref $dateMs")
        return true
    }
}
