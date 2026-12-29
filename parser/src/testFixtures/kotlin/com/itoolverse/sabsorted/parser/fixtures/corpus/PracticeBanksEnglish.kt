// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender

/** Banks of the practice set that write in English. Each has its own wording. */
val practiceBanksEnglish: List<Draft> =
    family("bank-quillstone", Language.ENGLISH, businessSender("DMQUIL", SenderType.TRANSACTIONAL)) {
        message(
            1,
            ExpectedCategory.MONEY,
            "Rs.2,450.00 debited from A/c XX4821 on 04-11-26 towards Gupta Kirana Demo. Bal" +
                " Rs.18,302.55. Not you? Reply NOQ. -Quillstone Bank",
            Expected(amountPaise = paise("2450.00"), payee = "Gupta Kirana Demo", transactionDate = on("2026-11-04")),
            alert = BankAlert.DEBIT,
        )
        message(
            2,
            ExpectedCategory.MONEY,
            "Rs.52,000.00 credited to A/c XX4821 on 01-11-26 by NEFT from Nila Travels. Bal" +
                " Rs.70,752.55. -Quillstone Bank",
            Expected(amountPaise = paise("52000.00"), payee = "Nila Travels", transactionDate = on("2026-11-01")),
            alert = BankAlert.CREDIT,
        )
        message(
            3,
            ExpectedCategory.MONEY,
            "Quillstone Card XX1190: INR 3,299.00 spent at Harit Nursery on 16-11-26. Avl limit" +
                " INR 46,701.00. Bill of INR 3,299.00 is due on 05-12-26.",
            Expected(
                amountPaise = paise("3299.00"),
                payee = "Harit Nursery",
                transactionDate = on("2026-11-16"),
                dueDate = on("2026-12-05"),
            ),
            arrival = on("2026-11-18"),
            alert = BankAlert.CARD_SPEND,
        )
        message(
            4,
            ExpectedCategory.MONEY,
            "Rs.180.00 sent by UPI from A/c XX4821 to chaijunction@demobank on 05-11-26. UPI Ref" +
                " 63X81. -Quillstone Bank",
            Expected(
                amountPaise = paise("180.00"),
                payee = "chaijunction@demobank",
                transactionDate = on("2026-11-05"),
            ),
            alert = BankAlert.UPI,
        )
        message(
            5,
            ExpectedCategory.MONEY,
            "Cash of Rs.5,000.00 withdrawn at ATM QB0442 from A/c XX4821 on 06-11-26. Bal" +
                " Rs.13,122.55. -Quillstone Bank",
            Expected(amountPaise = paise("5000.00"), transactionDate = on("2026-11-06")),
            alert = BankAlert.ATM,
        )
        message(
            6,
            ExpectedCategory.MONEY,
            "Balance in Quillstone A/c XX4821 as on 07-11-26 is Rs.13,122.55. Cheques in clearing" +
                " are not counted.",
            Expected(amountPaise = paise("13122.55")),
            alert = BankAlert.BALANCE,
        )
        message(
            7,
            ExpectedCategory.MONEY,
            "Alert: A/c XX4821 balance is Rs.412.10, below the Rs.1,000.00 minimum. Please add" +
                " funds to avoid charges. -Quillstone Bank",
            Expected(amountPaise = paise("412.10")),
            alert = BankAlert.LOW_BALANCE,
        )
        message(
            8,
            ExpectedCategory.MONEY,
            "Quillstone Card XX1190 statement: total due Rs.12,840.00, minimum due Rs.642.00, pay" +
                " by 22-11-26. View at https://cards.quillstone.example/s",
            Expected(amountPaise = paise("12840.00"), dueDate = on("2026-11-22")),
            alert = BankAlert.BILL_DUE,
        )
        message(
            1,
            ExpectedCategory.OTP,
            "482913 is the OTP for your Quillstone net banking login. It works for 10 minutes." +
                " Never tell it to anyone.",
            Expected(codes = listOf("482913"), validMinutes = 10),
            from = businessSender("DMQUIL", SenderType.SERVICE),
            alert = BankAlert.OTP,
        )
    } +
        family("bank-copperkite", Language.ENGLISH, businessSender("DMKITE", SenderType.TRANSACTIONAL, prefix = "VM")) {
            message(
                9,
                ExpectedCategory.MONEY,
                "Dear Customer, your account no. ending 7730 is debited with INR 999.00 on 08NOV26" +
                    " (auto-debit: Fernline Fiber). -Copperkite",
                Expected(amountPaise = paise("999.00"), payee = "Fernline Fiber", transactionDate = on("2026-11-08")),
                alert = BankAlert.DEBIT,
            )
            message(
                10,
                ExpectedCategory.MONEY,
                "Dear Customer, INR 1,25,000.00 has been deposited in your account ending 7730 on" +
                    " 02NOV26. Clear balance INR 3,41,207.80. -Copperkite",
                Expected(amountPaise = paise("125000.00"), transactionDate = on("2026-11-02")),
                alert = BankAlert.CREDIT,
            )
            message(
                11,
                ExpectedCategory.MONEY,
                "Thank you for using Copperkite Card ending 5521 for INR 649.00 at CineNook on" +
                    " 09NOV26. Spend limit left: INR 88,351.00.",
                Expected(amountPaise = paise("649.00"), payee = "CineNook", transactionDate = on("2026-11-09")),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                12,
                ExpectedCategory.MONEY,
                "UPI payment of INR 75.00 received in your account ending 7730 from ravi.k@demobank" +
                    " on 10NOV26. -Copperkite",
                Expected(amountPaise = paise("75.00"), payee = "ravi.k@demobank", transactionDate = on("2026-11-10")),
                alert = BankAlert.UPI,
            )
            message(
                13,
                ExpectedCategory.MONEY,
                "Dear Customer, INR 2,000.00 was taken out using your debit card ending 5521 at an" +
                    " ATM on 11NOV26. -Copperkite",
                Expected(amountPaise = paise("2000.00"), transactionDate = on("2026-11-11")),
                alert = BankAlert.ATM,
            )
            message(
                14,
                ExpectedCategory.MONEY,
                "Dear Customer, the available balance of account ending 7730 is INR 3,39,483.80." +
                    " -Copperkite",
                Expected(amountPaise = paise("339483.80")),
                alert = BankAlert.BALANCE,
            )
            message(
                15,
                ExpectedCategory.MONEY,
                "Your Copperkite account ending 7730 is running low. Available: INR 150.00. Keep at" +
                    " least INR 500.00.",
                Expected(amountPaise = paise("150.00")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                16,
                ExpectedCategory.MONEY,
                "Copperkite Card ending 5521: payment of INR 8,417.50 falls due on 27NOV26. Ignore if" +
                    " already paid.",
                Expected(amountPaise = paise("8417.50"), dueDate = on("2026-11-27")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                2,
                ExpectedCategory.OTP,
                "Use 7304 to approve payment of INR 4,999.00 at ZippyBasket on Copperkite Card ending" +
                    " 5521. OTP expires in 5 min.",
                Expected(
                    codes = listOf("7304"),
                    amountPaise = paise("4999.00"),
                    payee = "ZippyBasket",
                    validMinutes = 5,
                ),
                alert = BankAlert.OTP,
            )
        } +
        family("bank-lotusfern", Language.ENGLISH, businessSender("DMLOTF", SenderType.SERVICE)) {
            message(
                17,
                ExpectedCategory.MONEY,
                "Money out: ₹1,320 from Lotusfern a/c *2095 for Sharma Medicals Demo (12 Nov 2026)." +
                    " Left: ₹9,880.",
                Expected(
                    amountPaise = paise("1320"),
                    payee = "Sharma Medicals Demo",
                    transactionDate = on("2026-11-12"),
                ),
                alert = BankAlert.DEBIT,
            )
            message(
                18,
                ExpectedCategory.MONEY,
                "Money in: ₹28,500 to Lotusfern a/c *2095, salary from Blue Lantern Cafe (30 Oct" +
                    " 2026). Now: ₹38,380.",
                Expected(amountPaise = paise("28500"), payee = "Blue Lantern Cafe", transactionDate = on("2026-10-30")),
                alert = BankAlert.CREDIT,
            )
            message(
                19,
                ExpectedCategory.MONEY,
                "Card *6604 swiped for ₹2,150 (13 Nov 2026) at . YOUR AVAILABLE LIMIT IS ₹57,850." +
                    " -Lotusfern",
                Expected(amountPaise = paise("2150"), transactionDate = on("2026-11-13")),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                20,
                ExpectedCategory.MONEY,
                "You paid ₹460 to Demo Fuel Point by UPI on 14 Nov 2026 from a/c *2095. -Lotusfern",
                Expected(amountPaise = paise("460"), payee = "Demo Fuel Point", transactionDate = on("2026-11-14")),
                alert = BankAlert.UPI,
            )
            message(
                21,
                ExpectedCategory.MONEY,
                "ATM withdrawal of ₹1,500 on 15 Nov 2026, a/c *2095. Balance ₹5,770. -Lotusfern",
                Expected(amountPaise = paise("1500"), transactionDate = on("2026-11-15")),
                alert = BankAlert.ATM,
            )
            message(
                22,
                ExpectedCategory.MONEY,
                "Lotusfern a/c *2095 holds ₹5,770 today. Statement: https://lotusfern.example/st",
                Expected(amountPaise = paise("5770")),
                alert = BankAlert.BALANCE,
            )
            message(
                23,
                ExpectedCategory.MONEY,
                "Heads up: only ₹230 is left in Lotusfern a/c *2095. A ₹799 mandate is coming soon.",
                Expected(amountPaise = paise("230")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                24,
                ExpectedCategory.MONEY,
                "Lotusfern loan a/c *8812: EMI of ₹14,275 is due on 05 Dec 2026. Keep funds ready.",
                Expected(amountPaise = paise("14275"), dueDate = on("2026-12-05")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                3,
                ExpectedCategory.OTP,
                "<#> 603915 is your Lotusfern app code. It stops working in 3 minutes.",
                Expected(codes = listOf("603915"), validMinutes = 3),
                alert = BankAlert.OTP,
            )
        } +
        family("bank-marivale", Language.ENGLISH, businessSender("DMMARI", type = null)) {
            message(
                25,
                ExpectedCategory.MONEY,
                "MARIVALE: AC 0032 DR 7,80,000.00 ON 2026-11-17 RTGS TO NILA TRAVELS. CLR BAL" +
                    " 2,14,500.00",
                Expected(amountPaise = paise("780000.00"), payee = "Nila Travels", transactionDate = on("2026-11-17")),
                alert = BankAlert.DEBIT,
            )
            message(
                26,
                ExpectedCategory.MONEY,
                "MARIVALE: AC 0032 CR 2,50,00,000.00 ON 2026-11-18 RTGS. CLR BAL 2,52,14,500.00. RS" +
                    " 2.5 CRORE RECEIVED.",
                Expected(amountPaise = paise("25000000.00"), transactionDate = on("2026-11-18")),
                alert = BankAlert.CREDIT,
            )
            message(
                27,
                ExpectedCategory.MONEY,
                "MARIVALE: CARD 7781 POS 1,045.00 BLUE LANTERN CAFE 2026-11-19 AVL LMT 1,98,955.00",
                Expected(
                    amountPaise = paise("1045.00"),
                    payee = "Blue Lantern Cafe",
                    transactionDate = on("2026-11-19"),
                ),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                28,
                ExpectedCategory.MONEY,
                "MARIVALE: UPI DR 36.00 AC 0032 2026-11-20 TO auto.stand@demobank",
                Expected(
                    amountPaise = paise("36.00"),
                    payee = "auto.stand@demobank",
                    transactionDate = on("2026-11-20"),
                ),
                alert = BankAlert.UPI,
            )
            message(
                29,
                ExpectedCategory.MONEY,
                "MARIVALE: ATM WDL 10,000.00 AC 0032 2026-11-21 BAL 2,52,04,464.00",
                Expected(amountPaise = paise("10000.00"), transactionDate = on("2026-11-21")),
                alert = BankAlert.ATM,
            )
            message(
                30,
                ExpectedCategory.MONEY,
                "MARIVALE: BAL IN AC 0032 IS 2,52,04,464.00 AT EOD 2026-11-21",
                Expected(amountPaise = paise("25204464.00")),
                alert = BankAlert.BALANCE,
            )
            message(
                31,
                ExpectedCategory.MONEY,
                "MARIVALE: AC 0032 BAL 88.00 IS UNDER MINIMUM 2,500.00",
                Expected(amountPaise = paise("88.00")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                32,
                ExpectedCategory.MONEY,
                "MARIVALE: CARD 7781 DUES 23,110.00 PAYABLE BY 2026-12-08",
                Expected(amountPaise = paise("23110.00"), dueDate = on("2026-12-08")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                4,
                ExpectedCategory.OTP,
                "MARIVALE: 55180273 IS YOUR ONE TIME PASSWORD FOR FUND TRANSFER OF 15,000.00",
                Expected(codes = listOf("55180273"), amountPaise = paise("15000.00")),
                alert = BankAlert.OTP,
            )
        } +
        family(
            "bank-saffronpeak",
            Language.ENGLISH,
            businessSender("DMSAFF", SenderType.TRANSACTIONAL, prefix = "JD"),
        ) {
            message(
                33,
                ExpectedCategory.MONEY,
                "Hi Meena, we have taken Rs 3,000 from your savings a/c 6158 for your recurring" +
                    " deposit today, 01/11/2026. Saffronpeak",
                Expected(amountPaise = paise("3000"), transactionDate = on("2026-11-01")),
                alert = BankAlert.DEBIT,
            )
            message(
                34,
                ExpectedCategory.MONEY,
                "Hi Meena, Rs 640.25 landed in your savings a/c 6158 as quarterly interest on" +
                    " 31/10/2026. Saffronpeak",
                Expected(amountPaise = paise("640.25"), transactionDate = on("2026-10-31")),
                alert = BankAlert.CREDIT,
            )
            message(
                35,
                ExpectedCategory.MONEY,
                "Hi Meena, your Saffronpeak credit card 0917 paid Rs 5,499 to Threadloom on" +
                    " 03/11/2026. You can still spend Rs 34,501.",
                Expected(amountPaise = paise("5499"), payee = "Threadloom", transactionDate = on("2026-11-03")),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                36,
                ExpectedCategory.MONEY,
                "Hi Meena, your UPI transfer of Rs 1,200 to Farida went through on 04/11/2026." +
                    " Saffronpeak",
                Expected(amountPaise = paise("1200"), payee = "Farida", transactionDate = on("2026-11-04")),
                alert = BankAlert.UPI,
            )
            message(
                37,
                ExpectedCategory.MONEY,
                "Hi Meena, your card 4410 gave out Rs 4,000 at a cash machine on 05/11/2026." +
                    " Saffronpeak",
                Expected(amountPaise = paise("4000"), transactionDate = on("2026-11-05")),
                alert = BankAlert.ATM,
            )
            message(
                38,
                ExpectedCategory.MONEY,
                "Hi Meena, savings a/c 6158 stands at Rs 21,904 this morning. Saffronpeak",
                Expected(amountPaise = paise("21904")),
                alert = BankAlert.BALANCE,
            )
            message(
                39,
                ExpectedCategory.MONEY,
                "Hi Meena, savings a/c 6158 has slipped to Rs 75. Top up before your next instalment." +
                    " Saffronpeak",
                Expected(amountPaise = paise("75")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                40,
                ExpectedCategory.MONEY,
                "Hi Meena, Rs 2,880 is due on Saffronpeak credit card 0917 by 18/11/2026. Pay in the" +
                    " app.",
                Expected(amountPaise = paise("2880"), dueDate = on("2026-11-18")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                5,
                ExpectedCategory.OTP,
                "Hi Meena, your Saffronpeak passcode to add a new payee is 30471. We will never ring" +
                    " you to ask for it.",
                Expected(codes = listOf("30471")),
                alert = BankAlert.OTP,
            )
        }
