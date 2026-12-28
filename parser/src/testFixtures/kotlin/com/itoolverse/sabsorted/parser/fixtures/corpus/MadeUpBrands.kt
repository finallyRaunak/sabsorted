// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

/**
 * Every bank, business, office and person in the message sets. All are invented.
 * Sender codes start with `DM` or are plain filler numbers, so that none is a registered one.
 */
object MadeUpBrands {
    class Brand(
        val code: String,
        /** The names a message may use for it, in any script. */
        val names: List<String>,
    )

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
            Brand("DMHARB", listOf("Harbourlight Bank", "Harbourlight")),
            Brand("DMVOAK", listOf("Velvetoak Bank", "Velvetoak")),
            Brand("DMSUNM", listOf("Sunmeadow Bank", "Sunmeadow")),
            Brand("DMIRNW", listOf("आयरनविलो बैंक", "आयरनविलो", "Ironwillow")),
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

    /** Senders that are not in the official format: digit-only codes and other letters. */
    val otherSenders = listOf("50999", "51888", "DemoShop", "DEMOINFO", "Demo Alerts")

    /** People and shops that messages name. */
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
        )

    val codes: Set<String> = (banks + businesses + government).map { it.code }.toSet()

    val names: List<String> = (banks + businesses + government).flatMap { it.names } + people
}
