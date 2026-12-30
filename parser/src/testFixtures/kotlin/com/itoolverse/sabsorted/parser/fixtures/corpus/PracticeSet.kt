package com.itoolverse.sabsorted.parser.fixtures.corpus

/** The messages that sorting rules are written and tried against. */
object PracticeSet {
    val all: List<LabelledSms> =
        numbered(
            "practice",
            practiceBanksEnglish + practiceBanksIndian + practiceMoney + practiceOtp + practiceOrders +
                practiceOffers + practicePeople + practiceGeneral + practiceUnsaved + practiceTraps +
                practiceScenarios + practiceIndianMoney,
        ) + everyday("practice", practiceIndianOrders)
}
