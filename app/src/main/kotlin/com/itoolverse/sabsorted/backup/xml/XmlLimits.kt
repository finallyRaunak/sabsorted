package com.itoolverse.sabsorted.backup.xml

private const val KIB = 1024
private const val MIB = 1024 * KIB
private const val ELEMENT = 48 * MIB
private const val KEPT = 4 * MIB
private const val ATTACHMENT = 32 * MIB
private const val LEFT_OUT = 1_000
private const val ADDRESSES = 1_000
private const val ATTRIBUTES = 256
private const val NAME = 256
private const val DEPTH = 16
private const val PARTS = 100
private const val MESSAGES = 5_000_000

/** What a file from a stranger may ask for (DATA-32, DATA-33). Changed only by tests. */
data class XmlLimits(
    /** One tag with all its attributes. */
    val elementChars: Int = ELEMENT,
    /** What one message may keep in memory: texts, names, addresses. Attachment data goes to a file. */
    val keptChars: Int = KEPT,
    val attachmentBytes: Int = ATTACHMENT,
    val partsWithContent: Int = PARTS,
    val partsLeftOut: Int = LEFT_OUT,
    val addresses: Int = ADDRESSES,
    val attributes: Int = ATTRIBUTES,
    val nameChars: Int = NAME,
    val depth: Int = DEPTH,
    val messages: Int = MESSAGES,
)
