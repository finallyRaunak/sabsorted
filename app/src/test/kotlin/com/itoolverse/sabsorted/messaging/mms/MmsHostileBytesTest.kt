package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

private val VECTORS = listOf(LAB_NOTICE, LAB_RETRIEVED)

/** The bytes come from anyone who can send to this phone. A throw or a loop fails these. */
class MmsHostileBytesTest {
    @Test(timeout = 4_000)
    fun everyTruncationGivesAnAnswer() {
        VECTORS.forEach { bytes ->
            (0..bytes.size).forEach { readMms(bytes.copyOf(it)) }
        }
    }

    @Test(timeout = 4_000)
    fun aMessageCutShortIsNeverTakenForAWholeOne() {
        (0 until LAB_RETRIEVED.size).forEach {
            assertEquals("$it", MmsRead.Unreadable, readMms(LAB_RETRIEVED.copyOf(it)))
        }
    }

    @Test(timeout = 4_000)
    fun everyByteChangedGivesAnAnswer() {
        VECTORS.forEach { bytes ->
            bytes.indices.forEach { at ->
                listOf(0x00, 0x1F, 0x7F, 0x80, 0xFF).forEach { value ->
                    readMms(bytes.copyOf().also { it[at] = value.toByte() })
                }
            }
        }
    }

    @Test(timeout = 4_000)
    fun randomBytesGiveAnAnswer() {
        val random = Random(20_260_101)
        repeat(6_000) {
            val noise = random.nextBytes(random.nextInt(200))
            readMms(noise)
            val vector = VECTORS[it % VECTORS.size]
            readMms(vector.copyOf(random.nextInt(vector.size + 1)) + noise)
        }
    }

    @Test(timeout = 4_000)
    fun aClaimedSizeIsNeverBelieved() {
        val huge = intArrayOf(0x8F, 0xFF, 0xFF, 0xFF, 0x7F)
        val start = Bytes().raw(0x8C, 0x84, 0x84, 0xA3).done()

        val lies =
            listOf(
                Bytes()
                    .raw(start)
                    .raw(*huge)
                    .done(),
                Bytes()
                    .raw(start)
                    .uintvar(1)
                    .raw(*huge)
                    .raw(*huge)
                    .done(),
                Bytes()
                    .raw(start)
                    .uintvar(1)
                    .uintvar(1)
                    .raw(*huge)
                    .raw(0x83)
                    .done(),
                Bytes().raw(0x8C, 0x82, 0x96, 0x1F).raw(*huge).done(),
                Bytes().raw(0x8C, 0x82, 0x88, 0x1F).raw(*huge).done(),
            )

        lies.forEach { assertEquals(MmsRead.Unreadable, readMms(it)) }
    }

    @Test(timeout = 4_000)
    fun partsNestedWithoutEndAreNotFollowed() {
        var body = Bytes().uintvar(0).done()
        repeat(5_000) {
            val headers = Bytes().length(1).raw(0xA3)
            body = Bytes().uintvar(1).part(headers, body).done()
            if (body.size > 60_000) return@repeat
        }

        readMms(Bytes().raw(0x8C, 0x84, 0x84, 0xA3).raw(body).done())
    }
}
