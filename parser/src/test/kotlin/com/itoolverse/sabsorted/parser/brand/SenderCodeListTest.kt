// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.brand

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sender.readSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.security.MessageDigest

private val ENDINGS = listOf("-P", "-S", "-T", "-G", "")

// The list as it is meant to be. A change to `sender-codes.tsv` changes these with it.
private val WITH_A_CATEGORY =
    "AXISBK BOBOTP BOBTXN CANBNK HDFCBK HDFCBN INDBNK RBLBNK SBIBNK SBICRD SBIMFD UNIONB".split(' ')

private val CODES_OF_EACH_BRAND =
    (
        "adani_electricity_mumbai:2 adani_gas:1 airtel:137 ajmer_vidyut_vitran_nigam:1 amazon:3 " +
            "american_express:16 apepdcl:1 assam_power_distribution:1 au_small_finance_bank:5 axis:10 " +
            "bajaj_finance:1 bhagyanagar_gas:1 bharat_petroleum:4 bigbasket:2 blinkit:5 blue_dart:1 " +
            "bob:15 bses_rajdhani:3 bses_yamuna:1 bsnl:1 canara:4 cesc:1 cred:1 delhivery:3 federal_bank:3 " +
            "flipkart:9 gujarat_gas:1 hdfc:25 hp_gas:12 icici:14 idfc_first:8 indane:10 india_post:5 " +
            "india_post_payments_bank:7 indian_bank:2 indian_oil_adani_gas:1 indian_railways:2 indigo:2 " +
            "indraprastha_gas:6 indusind:3 irctc:3 jio:43 jodhpur_vidyut_vitran_nigam:1 " +
            "kalyan_jewellers:1 kotak:4 kseb:1 lenskart:6 lic:1 mahanagar_gas:1 max_fashion:1 meesho:22 " +
            "msedcl:2 myntra:2 noida_power:4 north_bihar_power:1 ola:19 pantaloons:1 paytm:8 phonepe:2 " +
            "pnb:12 rapido:4 rbi:1 rbl:19 redbus:1 sbi:288 swiggy:20 tangedco:1 tata_power:1 " +
            "tata_power_delhi:1 telangana_northern_power:1 telangana_southern_power:4 torrent_power:1 " +
            "union_bank:1 up_power_corporation:2 uttarakhand_power_corporation:1 wbsedcl:2 yes_bank:4 " +
            "zerodha:1"
    ).split(' ')
        .associate { it.substringBefore(':') to it.substringAfter(':').toInt() }

private const val DIGEST = "1b27248fa1102abedd45d7c14e692278292d0cb0d816db093da8f1a1853ff95e"

private const val AFTER_A_CHANGE =
    "The list changed. If that is meant, update the counts and the categories in this test, set DIGEST to the " +
        "new value, and raise RULE_VERSION (docs/adding-a-brand.md)."

// Listed for their sender codes only: none of their names is looked for in a message yet.
private val NAMES_NOT_IN_TEXT =
    (
        "redbus indigo pantaloons max_fashion kalyan_jewellers indian_railways cesc bigbasket " +
            "rapido federal_bank cred myntra meesho swiggy blinkit delhivery blue_dart " +
            "india_post_payments_bank adani_electricity_mumbai ajmer_vidyut_vitran_nigam " +
            "assam_power_distribution apepdcl jodhpur_vidyut_vitran_nigam noida_power north_bihar_power " +
            "telangana_northern_power telangana_southern_power tangedco tata_power_delhi tata_power " +
            "torrent_power up_power_corporation uttarakhand_power_corporation adani_gas bhagyanagar_gas " +
            "bharat_petroleum gujarat_gas hp_gas indane indian_oil_adani_gas indraprastha_gas " +
            "mahanagar_gas au_small_finance_bank american_express ola lenskart zerodha"
    ).split(' ')

/** What the bundled list of sender codes gives a brand to, and what it never does (RULE-14). */
class SenderCodeListTest {
    private val directory = BrandDirectory.bundled
    private val listed = BrandFile.bundledCodes(BrandFile.bundledBrands())

    private fun brandOf(sender: String) = directory.match(readSender(sender))?.brand?.id

    @Test
    fun `only these codes have a category, and it is money`() {
        val categorised = listed.filter { it.category != null }
        assertEquals(WITH_A_CATEGORY, categorised.map { it.code }.sorted(), AFTER_A_CHANGE)
        assertEquals(setOf(Category.MONEY), categorised.map { it.category }.toSet())
    }

    @Test
    fun `each brand has its number of codes`() =
        assertEquals(CODES_OF_EACH_BRAND, listed.groupingBy { it.brandId }.eachCount(), AFTER_A_CHANGE)

    @Test
    fun `no code has changed its spelling, brand or category`() {
        val lines = listed.map { "${it.code} ${it.brandId} ${it.category?.name ?: "-"}\n" }.sorted()
        val bytes = MessageDigest.getInstance("SHA-256").digest(lines.joinToString("").toByteArray())
        assertEquals(DIGEST, bytes.joinToString("") { "%02x".format(it) }, AFTER_A_CHANGE)
    }

    @Test
    fun `a brand listed for its codes has no name that is looked for in a message`() {
        val brands = BrandFile.bundledBrands().associateBy { it.id }
        val searched =
            NAMES_NOT_IN_TEXT.filter { id ->
                val brand = brands[id]
                brand == null || !brand.namesNotForText.containsAll(brand.otherNames + brand.name)
            }
        assertEquals(emptyList<String>(), searched)
    }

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
                    "LENSKT:lenskart ZRODHA:zerodha ICICIB:icici JioSvc:jio " +
                    "ICICIT:icici ICICIO:icici BSNLIN:bsnl"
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

    // The name on the code is not the brand's or its registered owner differs, or no public source states it.
    @Test
    fun `codes that are left out have no brand`() {
        val left =
            (
                "ViCARE VICARE SBICMP TATACC LICCRD JABONG ZOMATO INCTAX ITDCPC ITDEPT " +
                    "ITDEFL EPFOHO ADHAAR INDMNY INDMOC INDMOM INDMON RAPIDS BIGBAG BSNLTV BESCOM " +
                    "SRISRI MYDALA ALERT SMGPAY TATACD TATAMR SWAYAM"
            ).split(' ')
        val wrong = left.flatMap { code -> ENDINGS.map { "AX-$code$it" } }.filter { brandOf(it) != null }
        assertEquals(emptyList<String>(), wrong)
    }
}
