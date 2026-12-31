package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeldAlertStateTest {
    private val locked = AlertState(privacy = AlertPrivacy(appLock = true))
    private val file = FakeAlertStateFile(AlertState())
    private var reads = 0
    private val held =
        HeldAlertState(
            object : AlertStateFile by file {
                override fun read() = file.read().also { reads++ }
            },
        )

    @Test
    fun `the file is read once, however often the state is asked for`() {
        repeat(3) { held.read() }

        assertEquals(1, reads)
    }

    @Test
    fun `a change and a delete are seen at the next read`() {
        held.read()

        held.update { locked }
        assertEquals(locked, held.read())

        held.delete()
        assertNull(held.read())
    }

    @Test
    fun `a state that could not be read is asked for again`() {
        file.state = null
        assertNull(held.read())

        file.state = locked

        assertEquals(locked, held.read())
    }

    @Test
    fun `a read that a change overtook is not kept`() {
        lateinit var overtaken: HeldAlertState
        var isFirst = true
        overtaken =
            HeldAlertState(
                object : AlertStateFile by file {
                    override fun read(): AlertState? {
                        val old = file.state
                        if (isFirst) {
                            isFirst = false
                            overtaken.update { locked }
                        }
                        return old
                    }
                },
            )

        overtaken.read()

        assertEquals(locked, overtaken.read())
    }
}
