package com.itoolverse.sabsorted.ui.brand

import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class BrandLogoTest {
    // A made-up drawable for a brand the parser lists.
    private val logo = BrandLogo(1)
    private val logos = mapOf("hdfc" to logo)

    // The real path: the parser reads the id from the whole sender, and the app stores it.
    private fun idOf(
        sender: String?,
        body: String = "",
    ) = MessageSorter().sort(IncomingMessage(sender, body, Instant.EPOCH, ZoneOffset.UTC)).sender.brandId

    private fun logoOf(
        sender: String?,
        body: String = "",
    ) = brandLogo(idOf(sender, body), logos)

    @Test
    fun `an official header with a listed code has the brand's logo`() {
        assertEquals("hdfc", idOf("AX-HDFCBK-S"))
        assertSame(logo, logoOf("AX-HDFCBK-S"))
    }

    @Test
    fun `a listed header without an ending has the logo too`() {
        assertSame(logo, logoOf("AX-HDFCBK"))
    }

    @Test
    fun `the codes of one brand share its logo`() {
        assertSame(logo, logoOf("AX-HDFCBK-S"))
        assertSame(logo, logoOf("VM-HDFCBN-T"))
    }

    @Test
    fun `a phone number never has a logo`() {
        for (sender in listOf("+910000041872", "+91 00000 41872", "0000041872", "56161")) {
            assertNull(sender, logoOf(sender))
            assertNull(sender, logoOf(sender, "HDFC Bank: Rs 500.00 debited from a/c XX0000. AX-HDFCBK-S"))
        }
    }

    @Test
    fun `nothing but the exact header has a logo`() {
        val near =
            listOf(
                "AX-hdfcbk-S",
                "AX-HDFCBKS-S",
                "AX-HDFCB-S",
                "HDFCBK",
                "HDFC Bank",
                "HDFCBK offers",
                "AX-HDFCBK-S 0000041872",
                "Dear customer, HDFC Bank AX-HDFCBK-S",
                "",
                null,
            )

        for (sender in near) {
            assertNull("$sender", logoOf(sender))
        }
    }

    @Test
    fun `an id without a logo gives none`() {
        assertNull(brandLogo("no_such_brand", logos))
        assertNull(brandLogo(null, logos))
    }

    @Test
    fun `no logo is bundled yet`() {
        assertTrue(BUNDLED_LOGOS.isEmpty())
        assertNull(brandLogo("hdfc"))
    }
}
