package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.SkipReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XmlSafetyTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun root(inside: String) = "$HEADER<smses count=\"1\">$inside</smses>"

    @Test
    fun aDoctypeIsRefused() {
        assertRefused(FileProblem.NOT_A_BACKUP, "$HEADER<!DOCTYPE smses><smses></smses>", folder.root)
        assertRefused(FileProblem.NOT_A_BACKUP, "<!DOCTYPE smses SYSTEM \"file:///etc/hosts\"><smses/>", folder.root)
    }

    @Test
    fun anOutsideEntityIsNeverFollowed() {
        val secret = folder.newFile("secret").apply { writeText("SECRET") }
        val dtd = "<!DOCTYPE smses [<!ENTITY x SYSTEM \"${secret.toURI()}\">]>"
        assertRefused(FileProblem.NOT_A_BACKUP, "$dtd<smses>${sms("&x;")}</smses>", folder.root)
    }

    @Test
    fun anExpandingEntityIsRefused() {
        val bomb = "<!DOCTYPE smses [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;\">]>"
        assertRefused(FileProblem.NOT_A_BACKUP, "$bomb<smses>${sms("&b;")}</smses>", folder.root)
    }

    @Test
    fun aDoctypeInsideTheRootIsRefused() {
        assertRefused(FileProblem.NOT_A_BACKUP, root("<!DOCTYPE x>${sms()}"), folder.root)
    }

    @Test
    fun anEntityOfItsOwnEndsTheReading() {
        val got = read(root(sms("one") + sms("&x;") + sms("three")), folder.root)
        assertEquals(listOf("one"), got.sms.map { it.body })
        assertEquals(1, (got.end as ReadEnd.Damaged).afterMessages)
    }

    @Test
    fun anotherKindOfFileIsRefused() {
        for (other in listOf("", "   ", "hello", "<calls count=\"0\"></calls>", "<html><body/></html>", "<smses")) {
            assertRefused(FileProblem.NOT_A_BACKUP, other, folder.root)
        }
        val photo = XmlSource({ bytes(2_000).inputStream() }, folder.root)
        val thrown = runCatching { photo.readAll() }.exceptionOrNull()
        assertEquals(FileProblem.NOT_A_BACKUP.name, thrown?.message)
    }

    @Test
    fun anotherEncodingIsRefused() {
        assertRefused(FileProblem.NOT_A_BACKUP, "<?xml version='1.0' encoding='ISO-8859-1'?><smses/>", folder.root)
    }

    @Test
    fun tooDeepTooManyAttributesAndTooLongNamesAreRefused() {
        val deep = "<a>".repeat(20) + "</a>".repeat(20)
        assertRefused(FileProblem.OVER_LIMIT, root(deep), folder.root)
        val many = (1..300).joinToString(" ") { "a$it=\"1\"" }
        assertRefused(FileProblem.OVER_LIMIT, root("<sms $many />"), folder.root)
        assertRefused(FileProblem.OVER_LIMIT, root("<${"n".repeat(400)} />"), folder.root)
        assertRefused(FileProblem.OVER_LIMIT, root("<sms ${"n".repeat(400)}=\"1\" />"), folder.root)
    }

    @Test
    fun anElementOverItsSizeIsRefused() {
        val limits = XmlLimits(elementChars = 500)
        assertRefused(FileProblem.OVER_LIMIT, root(sms("x".repeat(600))), folder.root, limits)
        assertEquals(1, read(root(sms("x".repeat(100))), folder.root, limits).sms.size)
    }

    @Test
    fun aMessageThatKeepsTooMuchIsSkippedAndTheNextIsRead() {
        val limits = XmlLimits(keptChars = 500)
        val long = "x".repeat(200)
        val got =
            read(
                smses(sms("y".repeat(600)), mms(textPart(long) + textPart(long) + textPart(long)), sms("after")),
                folder.root,
                limits,
            )
        assertEquals(listOf("after"), got.sms.map { it.body })
        assertTrue(got.mms.isEmpty())
        assertEquals(2, got.skipped[SkipReason.OVER_LIMIT])
    }

    @Test
    fun partsBeyondTheLimitsAreMarkedAndCounted() {
        val limits = XmlLimits(attachmentBytes = 10, partsWithContent = 2, partsLeftOut = 2)
        val big = dataPart(base64(bytes(11)))
        val small = dataPart(base64(bytes(3)))
        val got = read(smses(mms(big + small + small + small + small)), folder.root, limits)
        val parts = got.mms.single().parts
        assertEquals(listOf(true, false, false, true), parts.map { it.leftOut })
        assertEquals(listOf(11L, 3L, 3L, 3L), parts.map { it.size })
        assertEquals(1, got.mms.single().moreLeftOut)
        assertEquals(0, got.content(1, 0).size)
        assertEquals(3, got.content(1, 2).size)
    }

    @Test
    fun tooManyAddressesOrMessagesAreRefused() {
        val many = (1..5).joinToString("") { addr("+91555000000$it", 151) }
        val got = read(smses(mms(textPart("a"), many)), folder.root, XmlLimits(addresses = 4))
        assertEquals(1, got.skipped[SkipReason.OVER_LIMIT])
        assertRefused(FileProblem.OVER_LIMIT, smses(sms(), sms(), sms()), folder.root, XmlLimits(messages = 2))
    }
}
