package com.itoolverse.sabsorted.backup.file

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Files made once, by the first version of the writer, and never made again: they show that the format has not
 * drifted. Made-up messages; the passphrase is [PASSPHRASE], with small Argon2 settings.
 */
class BackupFixedFileTest {
    private val expected =
        listOf(
            """1 {"created_at":1798459200000,"app_version":"1.0.0","rule_version":1,"recipe":1}""",
            """2 {"n":1,"address":"+915550000001","body":"See you at six 😀",""" +
                """"date":1798455600123,"box":"inbox","read":true}""",
            """3 {"n":2,"addresses":[{"role":"from","address":"+915550000002"},""" +
                """{"role":"to","address":"+445550000003"}],""" +
                """"date":1798455660000,"box":"inbox","read":false,"subject":"Photo",""" +
                """"parts":[{"index":0,"type":"text/plain","text":"The garden"},""" +
                """{"index":1,"type":"image/jpeg","name":"garden.jpg","size":9},""" +
                """{"index":2,"type":"video/mp4","size":40000000,"left_out":true}]}""",
            "4 0,0,0,2,0,1,0,0,0,0,0,7,14,21,28,35,42,49,56",
            """2 {"n":3,"date":5,"box":"failed","read":true,"send_state":"UNKNOWN"}""",
            """5 {"n":1,"starred_at":1798456000000,"decided_at":1798456000000}""",
            """6 {"chat_key":"p:+915550000001","pinned_at":6}""",
            """7 {"sender_key":"p:+915550000004","list":"blocked","created_at":7}""",
            """8 {"sender_key":"h:MADEUP","category":"offers","created_at":8,"removed_at":9}""",
            """9 {"rule_type":"word","value":"made up prize","created_at":10}""",
            """10 {"values":{"theme":"dark"}}""",
            """11 {"messages":3,"counts":{"1":1,"2":2,"3":1,"4":1,"5":1,"6":1,"7":1,"8":1,"9":1,"10":1}}""",
        )

    private fun check(
        name: String,
        unlock: Unlock,
    ) {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/backup/$name")).use { it.readBytes() }
        val reading = read(bytes, unlock)

        assertEquals(3, (reading.end as ReadEnd.Complete).messages)
        assertEquals(expected, reading.records.map(::shape))
    }

    @Test
    fun `a file without a passphrase is still read`() = check("open-v1.bin", Unlock.None)

    @Test
    fun `a file with a passphrase is still read`() =
        check("protected-v1.bin", Unlock.Passphrase(PASSPHRASE.toCharArray()))
}
