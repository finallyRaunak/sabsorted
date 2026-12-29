// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What makes a phone number's words a friend's talk, so that no bill, delivery or order is read in them.
// Narrower than the stops of automatic spam: a driver writes `I am at your gate`, a shop writes `we`.

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.spam.Stop
import com.itoolverse.sabsorted.parser.spam.stopsIn
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

private val OWNING = Phrases("my", "mera", "meri", "mere", "मेरा", "मेरी", "मेरे")

// Not `main`: it is also the Main of Main Road.
private val SPEAKING = Phrases("i", "i'm", "i've", "i'll", "i'd", "me", "mujhe", "मुझे", "मैं")

/** A question, a relative or `my`: enough for a delivery or an order. */
internal fun isFriendsTalk(text: MessageText): Boolean =
    Stop.QUESTION in stopsIn(text) || Stop.FAMILY.words.isIn(text) || OWNING.isIn(text)

/** For a bill, the writer speaking of themselves counts too. */
internal fun isFriendsBillTalk(text: MessageText): Boolean = isFriendsTalk(text) || SPEAKING.isIn(text)
