// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.brand

import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sender.readSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

private val ENDINGS = listOf("-P", "-S", "-T", "-G", "")

/** What the bundled list of sender codes gives a brand to, and what it never does (RULE-14). */
class SenderCodeListTest {
    private val directory = BrandDirectory.bundled
    private val listed = BrandFile.bundledCodes(BrandFile.bundledBrands())

    private fun brandOf(sender: String) = directory.match(readSender(sender))?.brand?.id

    @Test
    fun `a code of each brand is known`() {
        val samples =
            (
                "UNIONB:union_bank CANBNK:canara RBLBNK:rbl REDBUS:redbus INDIGO:indigo IndiGo:indigo " +
                    "PANTLS:pantaloons MAXFSN:max_fashion KALJEW:kalyan_jewellers IRSMSA:indian_railways " +
                    "IRSMSa:indian_railways CESCLM:cesc BIGBKT:bigbasket RAPIDO:rapido rapido:rapido " +
                    "FEDBNK:federal_bank CREDIN:cred MYNTRA:myntra MEESHO:meesho SWIGGY:swiggy GROFRS:blinkit " +
                    "DELVRY:delhivery BLUDRT:blue_dart IPBMSG:india_post_payments_bank " +
                    "ADANIE:adani_electricity_mumbai AJMSMS:ajmer_vidyut_vitran_nigam " +
                    "DAPDCL:assam_power_distribution APEPDC:apepdcl JDVVNL:jodhpur_vidyut_vitran_nigam " +
                    "NPCLBK:noida_power BSPHCL:north_bihar_power TNPDCL:telangana_northern_power " +
                    "TSSPDC:telangana_southern_power TANGED:tangedco TPDDLD:tata_power_delhi TATAPR:tata_power " +
                    "TPOWER:torrent_power UPPCLT:up_power_corporation UPCLUK:uttarakhand_power_corporation " +
                    "AGLGAS:adani_gas BGLGAS:bhagyanagar_gas BPCLIN:bharat_petroleum GUJGAS:gujarat_gas " +
                    "HPGASC:hp_gas INDANE:indane IOAGPL:indian_oil_adani_gas IGLDEL:indraprastha_gas " +
                    "MGLLTD:mahanagar_gas AUBANK:au_small_finance_bank AMEXIN:american_express OLACAB:ola " +
                    "LENSKT:lenskart ZRODHA:zerodha ICICIB:icici JioSvc:jio"
            ).split(' ')
                .map { it.substringBefore(':') to it.substringAfter(':') }
        val wrong = samples.filter { (code, brand) -> brandOf("AX-$code-S") != brand }
        assertEquals(emptyList<Pair<String, String>>(), wrong)
    }

    @Test
    fun `every listed code with every kind of ending gets its brand, and no category from the list for government`() {
        val wrong =
            listed.flatMap { code ->
                ENDINGS.map { "VM-${code.code}$it" }.filter { sender ->
                    val match = directory.match(readSender(sender))
                    val category = code.category.takeUnless { sender.endsWith("-G") }
                    match?.brand?.id != code.brandId || match.category != category
                }
            }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `another letter case gets no brand unless that spelling is listed too`() {
        val spellings = listed.map { it.code }.toSet()
        val wrong =
            spellings
                .flatMap { code ->
                    val swapped = code.map { if (it.isUpperCase()) it.lowercaseChar() else it.uppercaseChar() }
                    listOf(code.lowercase(), code.uppercase(), swapped.joinToString(""))
                }.filter { it !in spellings && brandOf("AX-$it-S") != null }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `a sender that is no business header never gets a brand`() {
        val others = listOf(phoneSender(n = 1), foreignSender(n = 1), "56767", "AX-650001", "650001")
        val bare = listed.map { it.code }.filterNot { code -> code.all(Char::isDigit) }
        val unknown = listed.map { "A1-${it.code}" } + listed.map { "AX-${it.code}-X" }
        assertEquals(emptyList<String>(), (others + bare + unknown).filter { brandOf(it) != null })
    }

    // The name on the code and its registered owner differ, or no public source states it.
    @Test
    fun `codes that are left out have no brand`() {
        val left =
            (
                "ViCARE VICARE SBICMP TATACC LICCRD JABONG ICICIT ICICIO BSNLIN ZOMATO INCTAX ITDCPC ITDEPT " +
                    "ITDEFL EPFOHO ADHAAR INDMNY INDMOC INDMOM INDMON RAPIDS BIGBAG BSNLTV BESCOM"
            ).split(' ')
        val wrong = left.flatMap { code -> ENDINGS.map { "AX-$code$it" } }.filter { brandOf(it) != null }
        assertEquals(emptyList<String>(), wrong)
    }
}
