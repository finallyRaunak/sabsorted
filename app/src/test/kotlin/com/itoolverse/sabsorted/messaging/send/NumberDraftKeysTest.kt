package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.store.NumberFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OWN = "+910000000009"
private const val FIRST = "+910000000001"
private const val SECOND = "+910000000002"
private const val LOCAL = "0000000001"

class NumberDraftKeysTest {
    private val formatter =
        object : NumberFormatter {
            override fun toE164(
                number: String,
                countryIso: String,
            ) = if (number == LOCAL) mapOf("IN" to FIRST, "US" to "+10000000001")[countryIso] else null
        }
    private val keys = NumberDraftKeys(formatter, { mapOf(1 to "IN", 2 to "US") }, { OwnNumbers(listOf(OWN)) })

    private fun now(vararg recipients: String) = runBlocking { keys.chatKeyNow(recipients.toList()) }

    @Test
    fun aFullNumberHasOneKeyWhateverTheSimCountries() {
        assertEquals(runBlocking { keys.chatKey(FIRST, 1) }, now(FIRST))
    }

    @Test
    fun aNumberInLocalFormIsNotMovedByTheCountryOfASim() {
        assertNull(now(LOCAL))
        assertNull(now(FIRST, LOCAL))
    }

    @Test
    fun theOwnNumberIsNotPartOfAGroup() {
        assertEquals(now(FIRST, SECOND), now(FIRST, SECOND, OWN))
    }

    @Test
    fun aGroupIsNotTakenForANumber() {
        assertTrue(isGroupChat(checkNotNull(now(FIRST, SECOND))))
    }

    @Test
    fun aStoredDraftIsKeyedByTheCountryOfItsSim() {
        assertEquals(runBlocking { keys.chatKey(FIRST, 1) }, runBlocking { keys.chatKey(LOCAL, 1) })
        assertNotEquals(runBlocking { keys.chatKey(FIRST, 1) }, runBlocking { keys.chatKey(LOCAL, 2) })
    }
}
