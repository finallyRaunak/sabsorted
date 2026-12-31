package com.itoolverse.sabsorted.messaging.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val OWN = "com.example.own"
private const val SENDTO = "android.intent.action.SENDTO"
private const val VIEW = "android.intent.action.VIEW"
private const val SEND = "android.intent.action.SEND"
private const val MULTIPLE = "android.intent.action.SEND_MULTIPLE"
private const val TEXT_EXTRA = "android.intent.extra.TEXT"
private const val SUBJECT_EXTRA = "android.intent.extra.SUBJECT"
private const val STREAM = "android.intent.extra.STREAM"
private const val PHONE = "+15550001111"
private const val OTHER = "+15550002222"

/** Stands for android.net.Uri, which a plain test has none of. */
private class Address(
    val text: String,
)

class ComposeRequestTest {
    private fun parse(
        link: String? = null,
        action: String? = SENDTO,
        vararg extras: Pair<String, Any?>,
    ) = composeRequest(
        OutsideIntent(action, link, mapOf(*extras)::get) { (it as? Address)?.text },
        OWN,
    )

    private fun share(vararg extras: Pair<String, Any?>) = parse(null, SEND, *extras)

    @Test
    fun theFourSchemesNameTheNumber() {
        listOf("sms", "smsto", "mms", "mmsto", "SMSTO").forEach { scheme ->
            listOf(SENDTO, VIEW).forEach { action ->
                assertEquals(listOf(PHONE), parse("$scheme:$PHONE", action).recipients)
            }
        }
        assertEquals(listOf(PHONE), parse("smsto://$PHONE").recipients)
    }

    @Test
    fun severalNumbersAreSeparatedByCommasAndSemicolons() {
        val request = parse("smsto:$PHONE,$OTHER;+15550003333%2C+15550004444,,$PHONE")

        assertEquals(listOf(PHONE, OTHER, "+15550003333", "+15550004444"), request.recipients)
    }

    @Test
    fun aPlusStaysAPlusAndSeparatorsGo() {
        assertEquals(listOf(PHONE), parse("sms:%2B1%20(555)%20000-11.11").recipients)
        assertEquals(listOf(PHONE), parse("sms:+1 555 000 1111").recipients)
        assertEquals(listOf("*121#"), parse("sms:*121%23").recipients)
        assertEquals(listOf("*121#"), parse("sms:*121#").recipients)
    }

    @Test
    fun whatIsNotANumberIsNoRecipient() {
        val request = parse("smsto:asha@example.com,AD-EXMPLE,1-800-FLOWERS,12+34,$PHONE,+,()")

        assertEquals(listOf(PHONE), request.recipients)
        assertEquals(listOf("asha@example.com", "AD-EXMPLE", "1-800-FLOWERS", "12+34", "+", "()"), request.notNumbers)
    }

    @Test
    fun theBodyOfTheQueryIsDecoded() {
        val request = parse("sms:$PHONE?body=two%20words%0Aand%20%E0%A4%A8%201+1&subject=hello%20there")

        assertEquals("two words\nand न 1+1", request.body)
        assertEquals("hello there", request.subject)
    }

    @Test
    fun anAmpersandThatWasNotEncodedDoesNotCutTheText() {
        assertEquals("Tom & Jerry&co", parse("sms:$PHONE?body=Tom%20& Jerry&co").body)
        assertEquals("a", parse("sms:$PHONE?foo=bar&body=a&x=y").body)
    }

    @Test
    fun aQuestionMarkAloneAndNoNumberAreFine() {
        assertEquals("hi", parse("sms:?body=hi").body)
        assertEquals(emptyList<String>(), parse("sms:?body=hi").recipients)
        assertTrue(parse("sms:?").isEmpty)
        assertTrue(parse("sms:").isEmpty)
    }

    @Test
    fun oneTextIsTakenAndSmsBodyWinsThenTheLinkThenExtraText() {
        val link = "sms:$PHONE?body=of%20link"

        assertEquals("of extra", parse(link, SENDTO, "sms_body" to "of extra", TEXT_EXTRA to "of text").body)
        assertEquals("of link", parse(link, SENDTO, TEXT_EXTRA to "of text").body)
        assertEquals("of text", parse("sms:$PHONE", SENDTO, TEXT_EXTRA to StringBuilder("of text")).body)
        assertEquals("same", parse("sms:?body=same", SEND, "sms_body" to "same", TEXT_EXTRA to "same").body)
        assertEquals("of link", parse(link, SENDTO, "sms_body" to "", TEXT_EXTRA to 7).body)
    }

    @Test
    fun theNumberOfTheLinkWinsOverTheAddressExtra() {
        assertEquals(listOf(PHONE), parse("sms:$PHONE", VIEW, "address" to OTHER).recipients)
        assertEquals(listOf(OTHER), parse(null, VIEW, "address" to OTHER).recipients)
        assertEquals(listOf(PHONE, OTHER), share("address" to "$PHONE; $OTHER").recipients)
    }

    @Test
    fun aShareHasTextSubjectAndAttachments() {
        val request =
            share(
                TEXT_EXTRA to "look",
                SUBJECT_EXTRA to "a subject",
                STREAM to Address("content://media/external/images/7"),
            )

        assertEquals("look", request.body)
        assertEquals("a subject", request.subject)
        assertEquals(listOf("content://media/external/images/7"), request.attachments)
        assertFalse(request.isEmpty)
    }

    @Test
    fun severalStreamsAndTextsAreTaken() {
        val request =
            parse(
                null,
                MULTIPLE,
                TEXT_EXTRA to arrayListOf("one", "two", "one", 5),
                STREAM to
                    arrayListOf(
                        Address("content://media/1"),
                        Address("content://media/2"),
                        Address("content://media/1"),
                        "content://media/3",
                        null,
                    ),
            )

        assertEquals("one\ntwo", request.body)
        assertEquals(listOf("content://media/1", "content://media/2"), request.attachments)
        assertEquals(2, request.refusedAttachments)
    }

    @Test
    fun anAddressWeCouldReadWithOurRightsIsRefused() {
        val refused =
            listOf(
                "file:///data/data/$OWN/databases/user.db",
                "/sdcard/x",
                "http://example.com/x",
                "CONTENT://media/1",
                "content://sms/inbox",
                "content://mms/part/1",
                "content://mms-sms/conversations",
                "content://0@sms/inbox",
                "content://10@mms-sms/x",
                "content://%73ms/inbox",
                "content://com.android.contacts/contacts",
                "content://contacts/people",
                "content://icc/adn",
                "content://telephony/siminfo",
                "content://call_log/calls",
                "content://$OWN/x",
                "content://$OWN.provider/x",
                "content:///x",
                "content:x",
                "content://sms\\x/inbox",
                "content://media\\..\\sms/inbox",
                "content://sms /inbox",
                "content://media/a b",
                "content://media/a\u0000",
                "content://media%5Cx/1",
                "content://SMS/inbox",
                "content://com.android.blockednumber/blocked",
                "content://media/" + "a".repeat(5_000),
            )

        refused.forEach { address ->
            val request = share(STREAM to Address(address))
            assertEquals(address.take(40), emptyList<String>(), request.attachments)
            assertEquals(1, request.refusedAttachments)
        }
        assertEquals(1, share(STREAM to Address("content://${OWN}er/x")).attachments.size)
    }

    @Test
    fun anOtherActionOrSchemeGivesNothing() {
        assertTrue(parse("sms:$PHONE", "android.intent.action.DELETE").isEmpty)
        assertTrue(parse("sms:$PHONE", null).isEmpty)
        assertTrue(parse("tel:$PHONE").isEmpty)
        assertTrue(parse("content://sms/1").isEmpty)
        assertTrue(parse("nonsense").isEmpty)
        assertTrue(parse(null).isEmpty)
    }

    @Test
    fun brokenEncodingIsKeptAsItIs() {
        assertEquals("100% sure %zz %4", parse("sms:?body=100% sure %zz %4").body)
        assertEquals("a�b", parse("sms:?body=a%FFb").body)
    }

    @Test
    fun anExtraThatCannotBeReadIsLeftOutAndTheRestStays() {
        val request =
            composeRequest(
                OutsideIntent(
                    SENDTO,
                    "sms:$PHONE?body=hi",
                    extra = { error("made-up unreadable parcel") },
                    addressOf = { error("made-up") },
                ),
                OWN,
            )

        assertEquals(listOf(PHONE), request.recipients)
        assertEquals("hi", request.body)
    }

    @Test
    fun aTextThatThrowsAsItIsReadIsLeftOut() {
        val bad =
            object : CharSequence by "x" {
                override val length: Int get() = error("made-up")
            }

        assertEquals("", share(TEXT_EXTRA to bad, "sms_body" to bad).body)
    }

    @Test
    fun aHugeTextIsCutAndSaidToBe() {
        val request = share(TEXT_EXTRA to "a".repeat(MOST_TEXT + 1), SUBJECT_EXTRA to "s".repeat(10_000))

        assertEquals(MOST_TEXT, request.body.length)
        assertEquals(setOf(ComposeCut.TEXT, ComposeCut.SUBJECT), request.cut)
        assertEquals(emptySet<ComposeCut>(), share(TEXT_EXTRA to "a".repeat(MOST_TEXT)).cut)
    }

    @Test
    fun whatIsLeftOutOfALongTextIsSaidAlsoWhenWhatStaysIsShort() {
        val text = "a" + "\u0000".repeat(3 * MOST_TEXT) + "end"

        val one = share(TEXT_EXTRA to text)
        val listed = share(TEXT_EXTRA to arrayListOf(text, "more"))

        assertEquals("a", one.body)
        assertEquals(setOf(ComposeCut.TEXT), one.cut)
        assertEquals(setOf(ComposeCut.TEXT), listed.cut)
    }

    @Test
    fun aNumberCutInHalfByTheLengthOfTheLinkIsNotTaken() {
        val request = parse("sms:" + ",".repeat(199_990) + PHONE)

        assertEquals(emptyList<String>(), request.recipients)
        assertEquals(setOf(ComposeCut.RECIPIENTS), request.cut)
    }

    @Test
    fun aCutNeverHalvesACharacter() {
        val request = share(TEXT_EXTRA to "a".repeat(MOST_TEXT - 1) + "😀")

        assertEquals("a".repeat(MOST_TEXT - 1), request.body)
        assertEquals(setOf(ComposeCut.TEXT), request.cut)
    }

    @Test
    fun aHugeLinkIsCutAndSaidToBe() {
        val long = parse("sms:$PHONE?body=" + "a".repeat(2_000_000))
        val manyInOne = parse("sms:" + "1".repeat(2_000_000))

        assertTrue(ComposeCut.TEXT in long.cut)
        assertEquals(MOST_TEXT, long.body.length)
        assertTrue(ComposeCut.RECIPIENTS in manyInOne.cut)
        assertEquals(emptyList<String>(), manyInOne.recipients)
    }

    @Test
    fun thousandsOfNumbersAndFilesAreBoundedAndSaidToBe() {
        val numbers = (1..5_000).joinToString(",") { "+1555000$it" }
        val files = ArrayList((1..5_000).map { Address("content://media/$it") })

        val request = parse("smsto:$numbers", MULTIPLE, STREAM to files)

        assertEquals(MOST_RECIPIENTS, request.recipients.size)
        assertEquals(MOST_ATTACHMENTS, request.attachments.size)
        assertEquals(setOf(ComposeCut.RECIPIENTS, ComposeCut.ATTACHMENTS), request.cut)
    }

    @Test
    fun controlCharactersAreTakenOutOfTheTextAndMakeNoNumber() {
        val request = parse("sms:123%00456?body=a%00b%1Bc%0D%0Ad%09e%C2%85")

        assertEquals("abc\nd\te", request.body)
        assertEquals(emptyList<String>(), request.recipients)
        assertEquals(listOf("123456"), request.notNumbers)
    }

    @Test
    fun nothingIsSaidOfTheContent() {
        val request = parse("sms:$PHONE?body=secret")

        assertFalse("secret" in request.toString() || "555" in request.toString())
        assertFalse("secret" in OutsideIntent(SEND, "sms:secret", { null }, { null }).toString())
    }

    @Test
    fun randomIntentsNeverThrowAndStayBounded() {
        val pieces = "sms: smsto: ? & = body= subject= , ; % %2 + 1 a".split(' ') + " "
        val extras =
            listOf<Any?>(null, 5, "", "x\u0000", listOf("a", 1), arrayListOf(Address("content://m/1")), ByteArray(2))
        repeat(2_000) { seed ->
            val random = Random(seed)
            val link = List(random.nextInt(12)) { pieces.random(random) }.joinToString("")
            val names = listOf("sms_body", "address", TEXT_EXTRA, SUBJECT_EXTRA, STREAM)
            val request =
                parse(
                    link,
                    listOf(SENDTO, VIEW, SEND, MULTIPLE).random(random),
                    *names.map { it to extras.random(random) }.toTypedArray(),
                )
            assertTrue(request.body.length <= MOST_TEXT)
            assertTrue(request.recipients.size <= MOST_RECIPIENTS)
        }
    }

    @Test
    fun theSameScreenMadeAgainHasTheSameNameAndHistoryHasNone() {
        assertEquals("kept", handInName("kept", isFromHistory = false) { "new" })
        assertEquals("kept", handInName("kept", isFromHistory = true) { "new" })
        assertEquals("new", handInName(null, isFromHistory = false) { "new" })
        assertNull(handInName(null, isFromHistory = true) { "new" })
    }
}
