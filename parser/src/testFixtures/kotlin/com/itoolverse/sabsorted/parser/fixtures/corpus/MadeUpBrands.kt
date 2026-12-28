// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

class Brand(
    val code: String,
    /** The names a message may use for it, in any script. */
    val names: List<String>,
)

/** The invented senders and names that a set may use. */
class BrandList(
    val banks: List<Brand> = emptyList(),
    val businesses: List<Brand> = emptyList(),
    val government: List<Brand> = emptyList(),
    /** Senders that are not in the official format: digit-only codes and other letters. */
    val otherSenders: List<String> = emptyList(),
    /** People and shops that messages name. */
    val people: List<String> = emptyList(),
) {
    val codes: Set<String> = (banks + businesses + government).map { it.code }.toSet()

    val names: List<String> = (banks + businesses + government).flatMap { it.names } + people

    operator fun plus(other: BrandList) =
        BrandList(
            banks = banks + other.banks,
            businesses = businesses + other.businesses,
            government = government + other.government,
            otherSenders = otherSenders + other.otherSenders,
            people = people + other.people,
        )
}

/**
 * The banks, businesses, offices and people of the practice set. All are invented.
 * Sender codes start with `DM` or are plain filler numbers, so that none is a registered one.
 */
object MadeUpBrands {
    val banks =
        listOf(
            Brand("DMQUIL", listOf("Quillstone Bank", "Quillstone")),
            Brand("DMKITE", listOf("Copperkite Bank", "Copperkite")),
            Brand("DMLOTF", listOf("Lotusfern Bank", "Lotusfern")),
            Brand("DMMARI", listOf("Marivale Bank", "Marivale")),
            Brand("DMSAFF", listOf("Saffronpeak Bank", "Saffronpeak")),
            Brand("DMTIDE", listOf("Tidewell Bank", "Tidewell")),
            Brand("DMPEBL", listOf("Pebbleford Bank", "Pebbleford")),
            Brand("DMNEEM", listOf("नीमग्रोव बैंक", "नीमग्रोव")),
        )

    val businesses =
        listOf(
            Brand("DMZIPB", listOf("ZippyBasket")),
            Brand("DMPIGN", listOf("ParcelPigeon", "पार्सलपिजन")),
            Brand("DMSKYL", listOf("Skylark Rail", "Skylark Air", "Skylark")),
            Brand("DMVOXW", listOf("Voxwave", "वॉक्सवेव")),
            Brand("DMGRID", listOf("BrightGrid Power", "BrightGrid", "ब्राइटग्रिड")),
            Brand("DMPPCH", listOf("PennyPouch")),
            Brand("DMTHRD", listOf("Threadloom", "थ्रेडलूम")),
            Brand("DMMNCH", listOf("MunchMitra")),
            Brand("DMCINE", listOf("CineNook")),
            Brand("DMMEDI", listOf("MediNest", "मेडिनेस्ट")),
            Brand("DMGASS", listOf("Cloudflame Gas", "Cloudflame")),
            Brand("DMFIBR", listOf("Fernline Fiber", "Fernline")),
            Brand("000123", emptyList()),
            Brand("009876", emptyList()),
        )

    /** Offices that send with the government ending. `DMKITS` is deliberately close to a bank's code. */
    val government =
        listOf(
            Brand("DMGOVT", listOf("Demo District Office")),
            Brand("DMSEVA", listOf("Demo Seva Kendra")),
            Brand("DMKITS", emptyList()),
            Brand("1000009", emptyList()),
        )

    val otherSenders = listOf("50999", "51888", "DemoShop", "DEMOINFO", "Demo Alerts")

    val people =
        listOf(
            "Asha",
            "Ravi",
            "Meena",
            "Imran",
            "Kabir",
            "Neha",
            "Farida",
            "Joseph",
            "आशा",
            "रवि",
            "मीना",
            "Chai Junction",
            "Gupta Kirana Demo",
            "Blue Lantern Cafe",
            "Sharma Medicals Demo",
            "Nila Travels",
            "Harit Nursery",
            "Demo Fuel Point",
            "Big Sale Mart Demo",
            "Deal Corner Demo",
        )

    val list =
        BrandList(
            banks = banks,
            businesses = businesses,
            government = government,
            otherSenders = otherSenders,
            people = people,
        )
}
