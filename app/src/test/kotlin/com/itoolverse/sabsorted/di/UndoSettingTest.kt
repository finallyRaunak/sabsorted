package com.itoolverse.sabsorted.di

import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.UndoTime
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.fake.SentRowsStore
import com.itoolverse.sabsorted.messaging.mms.SendFiles
import com.itoolverse.sabsorted.messaging.send.CHAT
import com.itoolverse.sabsorted.messaging.send.Departures
import com.itoolverse.sabsorted.messaging.send.DraftNotes
import com.itoolverse.sabsorted.messaging.send.SendWorld
import com.itoolverse.sabsorted.messaging.send.TEXT
import com.itoolverse.sabsorted.messaging.send.UndoTimer
import com.itoolverse.sabsorted.messaging.send.fromBox
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class UndoSettingTest {
    /** How long the app's sender waits before it hands a message over; null when it does not wait. */
    private fun waitFor(chosen: AppSettings): Long? =
        SendWorld().use { world ->
            var wait: Long? = null
            val sender =
                SendModule.sender(
                    databases = world.databasesThere,
                    store = world.store,
                    messages = SentRowsStore(world.store),
                    port = world.radio,
                    access =
                        object : SmsAccess {
                            override fun isReady() = true
                        },
                    results = world.recorder,
                    settings =
                        object : SettingsRepository {
                            override val settings = flowOf(chosen)

                            override suspend fun update(change: (AppSettings) -> AppSettings) = error("unused")
                        },
                    timer = UndoTimer { delayMs, _ -> wait = delayMs },
                    notes = DraftNotes(world.folderRoot),
                    keys = world.draftKeys,
                    lock = SendLock(),
                    departures = Departures(),
                    numbers = KnownNumbers(FakePhoneState()),
                    files = SendFiles(world.folderRoot),
                )
            world.draft(TEXT, CHAT)
            runBlocking { sender.fromBox(CHAT, listOf(CHAT), 1) }
            assertEquals(if (wait == null) 1 else 0, world.radio.handOvers.size)
            wait
        }

    @Test
    fun theUndoTimeThePersonChoseReachesTheSender() =
        assertEquals(
            mapOf(
                UndoTime.OFF to null,
                UndoTime.SECONDS_3 to 3_000L,
                UndoTime.SECONDS_5 to 5_000L,
                UndoTime.SECONDS_10 to 10_000L,
            ),
            UndoTime.entries.associateWith { waitFor(AppSettings(undoTime = it)) },
        )

    @Test
    fun nothingWaitsUntilThePersonAsksForIt() = assertEquals(null, waitFor(AppSettings()))
}
