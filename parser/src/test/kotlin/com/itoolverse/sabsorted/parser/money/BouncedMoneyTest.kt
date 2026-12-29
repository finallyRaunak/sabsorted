// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import org.junit.jupiter.api.Test

/** Money that bounced never moved; what was paid for a bounce did. */
class BouncedMoneyTest {
    @Test
    fun `money that bounced is neither credited nor debited`() =
        still(
            "Cheque for Rs 15,000 deposited in a/c XX4821 has bounced.",
            "Cheque for Rs 15,000 deposited in a/c XX4821 was dishonoured.",
            "Cheque of Rs 15,000 deposited in a/c XX4821 returned unpaid.",
            "Payment of Rs 999 from a/c XX4821 paid to KARTLY bounced.",
            "Rs 999 paid from a/c XX4821 did not go through.",
            "Rs 999 debited from a/c XX4821 was rejected.",
            "a/c XX4821 se Rs 999 debit nahi hua.",
        )

    @Test
    fun `money paid for a bounce is still paid`() =
        moves(
            MoneyDirection.DEBIT,
            "Charges Rs 590 debited from a/c XX4821.",
            "Rs 590 debited from a/c XX4821 for cheque bounced.",
            "Rs 590 debited from a/c XX4821 for cheque returned unpaid.",
            "Rs 590 debited from a/c XX4821 for your rejected mandate.",
            "Rs 590 debited from a/c XX4821 towards ECS dishonoured.",
            "Rs 590 debited from a/c XX4821 as charges since your cheque bounced.",
            "Rs 590 debited from a/c XX4821 as your mandate was rejected.",
        )

    @Test
    fun `talk of a failure that may happen takes nothing back`() =
        moves(
            MoneyDirection.DEBIT,
            "Rs 500 debited from a/c XX4821, in case of failure call us.",
            "a/c XX4821 se Rs 500 debit hua, agar aapse nahi hua to call karein.",
            "Rs 500 debited from a/c XX4821, pay every month without fail.",
            "Rs 500 debited from a/c XX4821, if rejected it returns.",
        )

    @Test
    fun `money that came back is still credited`() =
        moves(
            MoneyDirection.CREDIT,
            "Rs 500 credited to a/c XX4821 as your booking was rejected.",
            "Rs 500 credited to a/c XX4821 because the payment did not go through.",
        )
}
