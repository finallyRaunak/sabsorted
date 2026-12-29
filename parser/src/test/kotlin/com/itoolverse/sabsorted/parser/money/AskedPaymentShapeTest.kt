// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Near neighbours of the wordings that open or close a payment (RULE-27). */
class AskedPaymentShapeTest {
    // Direction, debit tag and whether a date is read.
    private fun read(body: String): String {
        val result = sorted(SERVICE, body)
        val tagged = result.tags.any { it.name == "DEBIT" }
        return "${result.money.direction} $tagged ${result.dates.transactionDate != null}"
    }

    private fun assertOpen(vararg bodies: String) = assertRead("null false false", bodies)

    private fun assertDebit(vararg bodies: String) = assertRead("DEBIT true true", bodies)

    private fun assertRead(
        expected: String,
        bodies: Array<out String>,
    ) {
        val wrong = bodies.indices.filter { read(bodies[it]) != expected }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `secure or secret before a code word is its name, not advice`() =
        assertOpen(
            "Your 3D Secure code for transaction of Rs 500 on card XX3456 has been sent to your mobile.",
            "3D Secure code for purchase of Rs 500 at KARTLY is sent to your mobile ending 4321.",
            "Your secure code for the purchase of Rs 500 on card XX3456 is 445566.",
            "Your secret code for the transaction of Rs 500 on card XX3456 is 445566.",
            "Enter your secret PIN for the withdrawal of Rs 500 from a/c XX3456.",
            "Secure PIN required for purchase of Rs 500 on card XX3456.",
            "Type your secret PIN to finish the purchase of Rs 500 on card XX3456.",
            "Confirm the purchase of Rs 500 on card XX3456. Your secret PIN is required.",
        )

    @Test
    fun `advice is read only where nothing asks for the code`() =
        assertOpen(
            "Keep your PIN safe while you enter it for the purchase of Rs 500 on card XX3456.",
            "Confirm the purchase of Rs 500 on card XX3456. Keep your PIN safe",
            "Confirm the purchase of Rs 500 on card XX3456 by replying YES. Keep your PIN safe. Enter it next.",
            "Keep your PIN safe for the purchase of Rs 500 on card XX3456.",
            "कार्ड XX3456 से Rs 500 के भुगतान की पुष्टि करें। अपना पिन दर्ज करें, पिन बदलते रहें",
            "Card XX3456 se Rs 500 ka purchase confirm karne ke liye secret PIN daalein.",
            "Card XX3456 se Rs 500 transaction approve karne ke liye apna secure code bhejein.",
        )

    @Test
    fun `advice after a request to approve changes nothing`() =
        assertOpen(
            "Please confirm the transaction of Rs 500 on card XX3456 by replying YES or NO. Keep your PIN safe.",
            "Confirm the purchase of Rs 500 on card XX3456 by replying YES. Keep your PIN safe.",
            "To confirm the withdrawal of Rs 500 from a/c XX3456, call 18001234. Keep your PIN safe.",
            "Reply YES to approve the purchase of Rs 500 on card XX3456. Change your PIN regularly.",
            "Purchase of Rs 500 on card XX3456 is on hold, confirm by replying YES. Keep your PIN safe.",
        )

    @Test
    fun `advice alone beside a card that was used leaves a debit`() =
        assertDebit(
            "Purchase of Rs 500 using card XX3456, keep your PIN safe.",
            "Purchase of Rs 500 using card XX3456, change your PIN regularly",
            "Purchase of Rs 500 using card XX3456, अपना पिन बदलते रहें",
        )

    @Test
    fun `a receipt code stands after the card and ends its sentence`() =
        assertOpen(
            "Type approval code 445566 for the purchase of Rs 500 on card XX3456.",
            "Submit auth code 445566 for withdrawal of Rs 500 on card XX3456.",
            "Provide approval code 445566 for the withdrawal of Rs 500 using card XX3456.",
            "Approval code 445566 for purchase of Rs 500 on card XX3456.",
            "Auth code 445566 for txn of Rs 500 on card XX3456.",
            "Purchase of Rs 500 using card XX3456 needs approval code 445566",
            "Purchase of Rs 500 using card XX3456, approval code 445566 required",
            "Purchase of Rs 500 using card XX3456, auth code 445566. Reply with it.",
            "Card XX3456 se Rs 500 ka purchase using card, approval code 445566 type karein",
            "कार्ड XX3456 using Rs 500 purchase, auth code 445566 दर्ज करें",
            "Purchase of Rs 500 using card XX3456, auth code to follow",
        )

    @Test
    fun `a PIN that is needed or to be typed keeps the payment open`() =
        assertOpen(
            "Purchase of Rs 500 using card XX3456 needs your PIN.",
            "Rs 500 kharch using card XX3456, PIN type karke aage badhein.",
            "Purchase of Rs 500 using card XX3456 and PIN required",
            "Purchase of Rs 500 using card XX3456 with PIN to be typed",
            "Purchase of Rs 500 using card XX3456 and PIN. Reply YES to go on.",
            "Rs 500 ka purchase using card XX3456 and PIN daalein",
            "Purchase of Rs 500 using card XX3456 और पिन दर्ज करें",
        )

    @Test
    fun `a number near OTP that is not stated as the code leaves a debit`() =
        assertDebit(
            "Transaction of Rs 500 on card XX3456 at KARTLY. To block OTP transactions SMS BLOCK 3456.",
            "Transaction of Rs 500 on card XX3456 at KARTLY. For OTP issues call 18001234.",
            "Purchase of Rs 500 at KARTLY on card XX3456. Not you? Call 18001234 for OTP block.",
            "Withdrawal of Rs 500 from a/c XX3456. Use OTP 4455 for cardless cash next time.",
            "Txn of Rs 500 on card XX3456 at KARTLY. Your order delivery OTP is 4455.",
            "Txn of Rs 500 on card XX3456 at KARTLY. OTP for delivery is 4455.",
            "Purchase of Rs 500 at KARTLY on card XX3456. 4455 is your OTP. Give it to the delivery agent.",
            "Transaction of Rs 500 on card XX3456. OTP helpline: 18001234.",
            "Transaction of Rs 500 on card XX3456. OTP सहायता के लिए 18001234 पर कॉल करें।",
            "Transaction of Rs 500 on card XX3456. OTP band karne ke liye 3456 par SMS karein.",
        )

    @Test
    fun `any word that a payment went through leaves a debit`() =
        assertDebit(
            "Txn of Rs 500 on card XX3456. OTP 445566 se verify hua.",
            "Transaction of Rs 500 on card XX3456 at KARTLY. OTP 445566 authentication passed.",
            "Transaction of Rs 500 on card XX3456 at KARTLY safal raha. OTP 445566.",
            "Withdrawal of Rs 500 from a/c XX3456 at ATM. OTP 445566 accepted.",
            "Transaction of Rs 500 on card XX3456 at KARTLY safal raha. OTP is 445566.",
            "Transaction of Rs 500 on card XX3456 at KARTLY. OTP is 445566 and it passed.",
            "445566 is your OTP. Transaction of Rs 500 on card XX3456 ho chuka hai.",
            "445566 is your OTP. Transaction of Rs 500 on card XX3456. धन्यवाद।",
            "445566 is your OTP. Transaction of Rs 500 on card XX3456. सफल रहा।",
            "445566 aapka OTP tha. Transaction of Rs 500 on card XX3456.",
        )

    @Test
    fun `a bound code beside a bare payment still opens it`() =
        assertOpen(
            "445566 is your OTP. Purchase of Rs 500 at KARTLY on card XX3456.",
            "OTP is: 445566. Transaction of Rs 500 on card XX3456.",
            "445566 is your OTP, do not share it. Txn of Rs 500 at KARTLY.",
            "445566 आपका ओटीपी है। Purchase of Rs 500 at KARTLY on card XX3456.",
            "आपका OTP 445566 है। किसी को न बताएं। Transaction of Rs 500 on card XX3456.",
            "445566 aapka OTP hai. Transaction of Rs 500 on card XX3456.",
            "Aapka OTP 445566 hai. Purchase of Rs 500 at KARTLY. Kisi ko na batayein.",
        )

    @Test
    fun `a very long sentence is read without failing`() {
        val details = " at KARTLY".repeat(350)
        assertDebit("445566 is your OTP. Purchase of Rs 500 on card XX3456$details.")
    }
}
