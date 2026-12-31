package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FollowReceiveTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scheduler = TestCoroutineScheduler()
    private val io = StandardTestDispatcher(scheduler)
    private val store = FakeReceiveStore()
    private val phone = FakePhoneState()
    private val done = mutableListOf<String>()

    @Test
    fun itReturnsAtOnceAndReadsTheCreatorBeforeTheRest() {
        val ref = store.smsRef(store.android.addSms("body" to "hi", "creator" to OWN_PACKAGE))
        val reduced = ReducedState(EndRecordFile(File(folder.root, "ends")), { NOW }, 7, { 1 }, { 1 })
        val start =
            MessagingStart(reduced, { done.add("sort") }, {}) {
                done.add("${it.word} ${phone.state.first().isSmsCreatorTrusted}")
            }
        val follow =
            FollowReceive(CoroutineScope(SupervisorJob()), io, CreatorCheck({ store }, phone, OWN_PACKAGE)) { start }

        follow.run(ref)
        assertEquals(emptyList<String>(), done)
        scheduler.advanceUntilIdle()

        assertEquals("held true", done.first())
        assertEquals(true, runBlocking { phone.state.first() }.isSmsCreatorTrusted)
    }
}
