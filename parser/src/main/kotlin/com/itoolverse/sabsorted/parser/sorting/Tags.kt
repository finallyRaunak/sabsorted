// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.Tag

/** Every tag that applies, the one a row shows first (RULE-38). */
internal fun tagsFor(
    found: Findings,
    category: Category,
): List<Tag> =
    listOfNotNull(
        Tag.CODE.takeIf { found.codes.codes.isNotEmpty() },
        Tag.REFUND.takeIf { found.refund != null },
        Tag.DEBIT.takeIf { found.movement?.direction == MoneyDirection.DEBIT },
        Tag.CREDIT.takeIf { found.movement?.direction == MoneyDirection.CREDIT },
        Tag.DUE.takeIf { found.bill != null },
        Tag.DELIVERY.takeIf { found.delivery != null },
        Tag.TRAVEL.takeIf { found.travel != null },
        Tag.GOVERNMENT.takeIf { found.sender.type == MessageType.GOVERNMENT },
        Tag.OFFER.takeIf { category == Category.OFFERS },
    )
