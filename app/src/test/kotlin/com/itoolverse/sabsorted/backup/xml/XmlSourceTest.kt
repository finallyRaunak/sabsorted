package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XmlSourceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun read(vararg elements: String) = read(smses(*elements), folder.root)

    @Test
    fun givesManifestMessagesAndEnd() {
        val got = read(sms(), mms(dataPart(base64(bytes(5)))))
        assertEquals(PRINT_RECIPE, (got.records.first() as BackupRecord.Manifest).recipe)
        val end = got.records.last() as BackupRecord.End
        assertEquals(2, end.messages)
        assertEquals(mapOf("1" to 1, "2" to 1, "3" to 1, "4" to 1), end.counts)
        assertEquals(2, (got.end as ReadEnd.Complete).messages)
        assertEquals(listOf(1, 2), got.records.filterIsInstance<BackupRecord.OfMessage>().map { it.n })
    }

    @Test
    fun readsTheFieldsOfAnSms() {
        val one =
            read(
                sms(extra = "date=\"1798455600123\" date_sent=\"1798455599000\" type=\"2\" read=\"0\" x=\"y\""),
            ).sms.single()
        assertEquals("+915550000001", one.address)
        assertEquals("Hello", one.body)
        assertEquals(1798455600123L, one.date)
        assertEquals(1798455599000L, one.dateSent)
        assertEquals(FileBox.SENT, one.box)
        assertEquals(false, one.read)
        assertNull(one.simSlot)
        assertNull(one.sendState)
    }

    @Test
    fun surrogatePairsWrittenAsTwoReferencesBecomeTheEmoji() {
        val got = read(sms("a &#55357;&#56832; &#x1F600; \uD83D\uDE00 नमस्ते"))
        assertEquals("a \uD83D\uDE00 \uD83D\uDE00 \uD83D\uDE00 नमस्ते", got.sms.single().body)
    }

    @Test
    fun referencesAndLineEndsAreRead() {
        val got = read(sms("&amp;&lt;&gt;&quot;&apos;&#9;&#10;&#13;&#12;a\r\nb\rc"))
        assertEquals("&<>\"'\t\n\r\uFFFDa\nb\nc", got.sms.single().body)
    }

    @Test
    fun theNullTextIsMissing() {
        val got = read(sms(body = "null", address = "null"), sms(body = "&#110;ull", address = ""))
        assertNull(got.sms[0].address)
        assertEquals("", got.sms[0].body)
        assertNull(got.sms[1].address)
        assertEquals("null", got.sms[1].body)
    }

    @Test
    fun sendersOfEveryKindAreKept() {
        val senders = listOf("+14155550100", "+447700900123", "AX-EXMPLE-S", "12345")
        assertEquals(senders, read(*senders.map { sms(address = it) }.toTypedArray()).sms.map { it.address })
    }

    private fun textPartAt(
        seq: String?,
        text: String,
    ) = "<part ${seq?.let { "seq=\"$it\"" }.orEmpty()} ct=\"text/plain\" text=\"$text\" />"

    private fun texts(vararg parts: String) =
        read(mms(parts.joinToString(""))).mms.single().let { one ->
            assertEquals(one.parts.indices.toList(), one.parts.map { it.index })
            one.parts.map { it.text }
        }

    @Test
    fun partsStandInTheOrderOfTheirNumbers() {
        assertEquals(listOf("First", "Second"), texts(textPartAt("1", "Second"), textPartAt("0", "First")))
        val layoutLast = texts(textPartAt("0", "b"), textPartAt("2", "c"), textPartAt("-1", "a"))
        assertEquals(listOf("a", "b", "c"), layoutLast)
    }

    @Test
    fun partsOfOneNumberOrNoneKeepTheOrderOfTheFile() {
        assertEquals(listOf("x", "y", "z"), texts(textPartAt("0", "x"), textPartAt("0", "y"), textPartAt("0", "z")))
        // As Android stores a part that was given no number: as 0.
        val mixed = texts(textPartAt("1", "c"), textPartAt(null, "a"), textPartAt("none", "b"))
        assertEquals(listOf("a", "b", "c"), mixed)
    }

    @Test
    fun aLayoutWithNoNumberKeepsItsPlaceInTheFile() {
        fun layout(number: String?) =
            "<part ${number?.let { "seq=\"$it\"" }.orEmpty()} ct=\"application/smil\" text=\"s\" />"
        val first = textPartAt("0", "a")
        val second = textPartAt("1", "b")

        assertEquals(listOf("s", "a", "b"), texts(layout(null), first, second))
        assertEquals(listOf("a", "s", "b"), texts(first, layout(null), second))
        assertEquals(listOf("a", "b", "s"), texts(first, second, layout(null)))
        // A number of its own places it, wherever it stands.
        assertEquals(listOf("s", "a", "b"), texts(first, second, layout("-1")))
        assertEquals(listOf("a", "s", "b"), texts(first, second, layout("0")))
    }

    @Test
    fun theBytesOfAPartMoveWithIt() {
        fun data(
            seq: Int,
            bytes: ByteArray,
        ) = "<part seq=\"$seq\" ct=\"image/jpeg\" data=\"${base64(bytes)}\" />"
        val first = bytes(70_000)
        val second = bytes(9)
        val left = "<part seq=\"1\" ct=\"video/mp4\" />"

        val got = read(mms(data(2, second) + left + data(0, first)))

        val parts = got.mms.single().parts
        assertEquals(listOf("image/jpeg", "video/mp4", "image/jpeg"), parts.map { it.type })
        assertEquals(listOf(false, true, false), parts.map { it.leftOut })
        assertArrayEquals(first, got.content(1, 0))
        assertArrayEquals(second, got.content(1, 2))
        // The bytes follow their message in the order of its parts.
        assertEquals(listOf(0, 0, 2), got.records.filterIsInstance<BackupRecord.Chunk>().map { it.part })
    }

    @Test
    fun aMissingOrZeroDateIsSkipped() {
        val got =
            read(
                sms(extra = "type=\"1\" read=\"1\""),
                sms(extra = "date=\"0\" type=\"1\" read=\"1\""),
                sms(extra = "date=\"yesterday\" type=\"1\" read=\"1\""),
                mms(textPart("a"), extra = "date=\"null\" msg_box=\"1\" read=\"1\""),
            )
        assertEquals(4, got.skipped[SkipReason.NO_DATE])
        assertEquals(0, (got.end as ReadEnd.Complete).messages)
    }

    @Test
    fun boxNumbersBecomeBoxes() {
        fun typed(type: String) = sms(body = type, extra = "date=\"5\" type=\"$type\" read=\"1\"")
        val got = read(*listOf("1", "2", "3", "4", "5", "6", "7", "x").map { typed(it) }.toTypedArray())
        assertEquals(
            listOf(FileBox.INBOX, FileBox.SENT, FileBox.FAILED, FileBox.FAILED, FileBox.FAILED),
            got.sms.map { it.box },
        )
        assertEquals(listOf(null, null, null, null, null), got.sms.map { it.sendState })
        assertEquals(1, got.skipped[SkipReason.DRAFT])
        assertEquals(2, got.skipped[SkipReason.UNREADABLE])
        val six = read(mms(textPart("a"), extra = "date=\"5\" msg_box=\"6\" read=\"1\""))
        assertEquals(1, six.skipped[SkipReason.UNREADABLE])
    }

    @Test
    fun aMissingReadMarkMeansUnread() {
        assertEquals(false, read(sms(extra = "date=\"5\" type=\"1\"")).sms.single().read)
    }

    @Test
    fun receiptsAndChatsOfOtherServicesAreSkipped() {
        val got =
            read(
                mms(textPart("a"), extra = "date=\"5\" msg_box=\"1\" m_type=\"134\""),
                sms(address = "abc@rcs.google.com"),
                sms(address = "x@bot.rcs.google.com"),
                sms(extra = "date=\"5\" type=\"1\" s_chat=\"1\""),
                mms(textPart("a"), addr("group@rcs.google.com", 137)),
                mms(textPart("a"), extra = "date=\"5\" msg_box=\"1\" address=\"+915550000001~a@RCS.google.com\""),
            )
        assertEquals(6, got.skipped[SkipReason.NOT_A_MESSAGE])
        assertEquals(0, (got.end as ReadEnd.Complete).messages)
    }

    @Test
    fun readsAPictureMessage() {
        val picture = bytes(200_000)
        val extra = "date=\"1798455660000\" date_sent=\"0\" msg_box=\"1\" read=\"0\" sub=\"Photo\" address=\"+910000\""
        val got = read(mms(textPart("The garden") + dataPart(base64(picture)), extra = extra))
        val one = got.mms.single()
        assertEquals(1798455660000L, one.date)
        assertNull(one.dateSent)
        assertEquals("Photo", one.subject)
        assertEquals(
            listOf("from" to "+915550000002", "to" to "insert-address-token"),
            one.addresses.map {
                it.role to
                    it.address
            },
        )
        assertEquals(listOf(0, 1), one.parts.map { it.index })
        assertEquals("The garden", one.parts[0].text)
        assertNull(one.parts[0].size)
        assertEquals("a.jpg", one.parts[1].name)
        assertEquals("image/jpeg", one.parts[1].type)
        assertEquals(200_000L, one.parts[1].size)
        val chunks = got.records.filterIsInstance<BackupRecord.Chunk>()
        assertEquals(listOf(65_536, 65_536, 65_536, 3_392), chunks.map { it.bytes.size })
        assertEquals(listOf(0, 1, 2, 3), chunks.map { it.chunk })
        assertArrayEquals(picture, got.content(1, 1))
        assertEquals(got.records.indexOf(one) + 1, got.records.indexOf(chunks[0]))
    }

    @Test
    fun theAddressListIsUsedOnlyWithoutAddrEntries() {
        fun parties(box: String) =
            read(mms(textPart("a"), "", "date=\"5\" msg_box=\"$box\" address=\"+15550100~+15550101\""))
                .mms
                .single()
                .addresses
                .map { it.role to it.address }
        assertEquals(listOf("from" to "+15550100", "to" to "+15550101"), parties("1"))
        assertEquals(listOf("to" to "+15550100", "to" to "+15550101"), parties("2"))
    }

    @Test
    fun aPartWithoutDataIsShownAsMissing() {
        val bare = "<part ct=\"video/mp4\" cl=\"null\" text=\"null\" />"
        val got = read(mms(bare + dataPart("null") + dataPart("")))
        val parts = got.mms.single().parts
        assertEquals(listOf(true, true, false), parts.map { it.leftOut })
        assertEquals(listOf(null, null, 0L), parts.map { it.size })
        assertNull(parts[0].name)
    }

    @Test
    fun badDataSkipsTheWholeMessage() {
        for (bad in listOf("abc", "ab=c", "a===", "ab!d", "QQ==QQ==")) {
            val got = read(mms(textPart("a") + dataPart(bad)), sms("after"))
            assertEquals(bad, 1, got.skipped[SkipReason.UNREADABLE])
            assertEquals(bad, listOf("after"), got.sms.map { it.body })
            assertEquals(bad, 0, got.records.count { it is BackupRecord.Chunk || it is BackupRecord.Mms })
        }
    }

    @Test
    fun unknownElementsCommentsAndTextAreIgnored() {
        val got =
            read(
                "<!-- made by a tool --><?xml-stylesheet href=\"sms.xsl\"?><other a=\"1\"><sms body=\"no\" date=\"1\" type=\"1\"/></other>",
                "<sms date=\"5\" type=\"1\" body=\"yes\">text <![CDATA[<sms/>]]></sms>",
            )
        assertEquals(listOf("yes"), got.sms.map { it.body })
        assertEquals(1, (got.end as ReadEnd.Complete).messages)
    }

    @Test
    fun aByteOrderMarkAndSingleQuotesAreRead() {
        val xml = "\uFEFF<?xml version='1.0'?><smses><sms date='5' type='1' body='a \"b\"'/></smses>"
        assertEquals("a \"b\"", read(xml, folder.root).sms.single().body)
    }
}
