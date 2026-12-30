// Made-up picture message bytes. The hex is what scripts/lab/pdu.py and mmsc.py build.

package com.itoolverse.sabsorted.messaging.mms

import java.io.ByteArrayOutputStream

internal const val LAB_SENDER = "+915550000001"
internal const val LAB_LOCATION = "http://mmsc.example/m/1"

internal fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

internal val LAB_NOTICE =
    hex(
        "8C82985431008D928919802B3931353535303030303030312F545950453D504C4D4E008A808E021000" +
            "8805810303F48083687474703A2F2F6D6D73632E6578616D706C652F6D2F3100",
    )

internal val LAB_RETRIEVED =
    hex(
        "8C84985231008D9285046B2B4D808919802B3931353535303030303030322F545950453D504C4D4E00" +
            "972B3931353535303030303030332F545950453D504C4D4E00972B3931353535303030303030342F545950453D504C4D4E00" +
            "9607EA436166C3A90084B3020E02038381EA8E746578742E7478740048690D0301A08E696D6167652E706E6700010203",
    )

internal val LAB_SEND_REQUEST_START = hex("8C80985431008D92890181")
internal val LAB_NOTIFY_RESPONSE = hex("8C83985431008D929581")
internal val LAB_ACKNOWLEDGEMENT = hex("8C85985231008D92")

/** Puts together the bytes of a test message by hand, so that nothing of the code under test builds them. */
internal class Bytes {
    private val out = ByteArrayOutputStream()

    fun raw(vararg values: Int) = apply { values.forEach(out::write) }

    fun raw(bytes: ByteArray) = apply { out.write(bytes) }

    fun text(value: String) =
        apply {
            val bytes = value.toByteArray()
            if (bytes.isNotEmpty() && bytes[0] < 0) out.write(0x7F)
            out.write(bytes)
            out.write(0)
        }

    /** A length in the short form, or quoted and in seven-bit groups. */
    fun length(value: Int) =
        apply {
            if (value <= 30) {
                out.write(value)
            } else {
                out.write(31)
                uintvar(value)
            }
        }

    fun uintvar(value: Int) =
        apply {
            var shift = 28
            while (shift > 0 && value ushr shift == 0) shift -= 7
            while (shift > 0) {
                out.write(0x80 or ((value ushr shift) and 0x7F))
                shift -= 7
            }
            out.write(value and 0x7F)
        }

    /** A header with a value that carries its own length and character set. */
    fun encoded(
        header: Int,
        charset: Int,
        text: ByteArray,
    ) = apply {
        val value = Bytes()
        if (charset > 127) value.raw(2, charset shr 8, charset and 0xFF) else value.raw(0x80 or charset)
        if (text.isNotEmpty() && text[0] < 0) value.raw(0x7F)
        value.raw(text).raw(0)
        raw(header).length(value.done().size).raw(value.done())
    }

    fun part(
        headers: Bytes,
        data: ByteArray,
    ) = uintvar(headers.done().size).uintvar(data.size).raw(headers.done()).raw(data)

    fun done(): ByteArray = out.toByteArray()
}
