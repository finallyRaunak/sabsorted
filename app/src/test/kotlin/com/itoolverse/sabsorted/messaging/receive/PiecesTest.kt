package com.itoolverse.sabsorted.messaging.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiecesTest {
    private fun piecesKeepingAll(text: String): List<String> {
        val pieces = piecesOf(text)
        assertEquals(text, pieces.joinToString(""))
        assertTrue(pieces.all { it.length in 1..PIECE_CHARS })
        return pieces
    }

    @Test
    fun aVowelSignStaysWithItsLetter() {
        val pieces = piecesKeepingAll("a".repeat(PIECE_CHARS - 1) + "\u0915\u093F" + "b")

        assertEquals("\u0915\u093Fb", pieces[1])
    }

    @Test
    fun joinedEmojiStayTogether() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"

        val pieces = piecesKeepingAll("a".repeat(PIECE_CHARS - 3) + family)

        assertEquals(family, pieces[1])
    }

    @Test
    fun aClusterLongerThanAPieceIsCutAndNoPairInIt() {
        val pieces = piecesKeepingAll("e" + "\u0301".repeat(PIECE_CHARS + 500))
        val pairs = piecesKeepingAll("e" + "\uDB40\uDD00".repeat(PIECE_CHARS))

        assertEquals(2, pieces.size)
        assertTrue(pairs.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
    }
}
