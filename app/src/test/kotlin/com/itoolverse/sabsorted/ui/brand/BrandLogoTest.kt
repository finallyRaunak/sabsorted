package com.itoolverse.sabsorted.ui.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandLogoTest {
    // A made-up drawable for a brand the parser lists.
    private val logo = BrandLogo(1)
    private val logos = mapOf("hdfc" to logo)

    @Test
    fun `an official header with a listed code has the brand's logo`() {
        assertEquals("hdfc", brandIdOf("AX-HDFCBK-S"))
        assertSame(logo, brandLogo("AX-HDFCBK-S", logos))
    }

    @Test
    fun `the codes of one brand share its logo`() {
        assertSame(logo, brandLogo("AX-HDFCBK-S", logos))
        assertSame(logo, brandLogo("VM-HDFCBN-T", logos))
    }

    @Test
    fun `a phone number never has a logo`() {
        for (sender in listOf("+910000041872", "+91 00000 41872", "0000041872", "56161")) {
            assertNull(sender, brandLogo(sender, logos))
        }
    }

    @Test
    fun `nothing but the exact header has a logo`() {
        val near =
            listOf(
                "AX-hdfcbk-S",
                "AX-HDFCBKS-S",
                "AX-HDFCB-S",
                "AX-HDFCBK",
                "HDFCBK",
                "HDFC Bank",
                "HDFCBK offers",
                "AX-HDFCBK-S 0000041872",
                "Dear customer, HDFC Bank AX-HDFCBK-S",
                "",
                null,
            )

        for (sender in near) {
            assertNull("$sender", brandLogo(sender, logos))
        }
    }

    @Test
    fun `no logo is bundled yet`() {
        assertTrue(BUNDLED_LOGOS.isEmpty())
        assertNull(brandLogo("AX-HDFCBK-S"))
    }
}
