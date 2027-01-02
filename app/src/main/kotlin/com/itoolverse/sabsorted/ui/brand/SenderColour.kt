package com.itoolverse.sabsorted.ui.brand

import java.util.Locale

private const val SENDER_COLOURS = 5

/** Which of the sender colours a name gets: the same on every phone and every start. */
fun senderColourIndex(name: String): Int =
    // String.hashCode is fixed by its contract.
    Math.floorMod(name.trim().lowercase(Locale.ROOT).hashCode(), SENDER_COLOURS)
