package com.itoolverse.sabsorted.messaging.receive

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.db.DatabaseKeeper
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.system.measureTimeMillis

/** A database that takes long to open, as during a migration. */
class DerivedMarksSlowTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val slow =
        object : SQLiteDriver {
            private val inner = GuardedDriver(BundledSQLiteDriver())

            override fun open(fileName: String): SQLiteConnection {
                Thread.sleep(2_500)
                return inner.open(fileName)
            }
        }

    @Test
    fun theLookUpStopsWaitingAfterASecond() {
        val keeper =
            DatabaseKeeper(folder.root, folder.newFolder("damaged"), FakePhoneState(), driver = slow)
        var says: Map<MessageRef, SortedAs>? = null

        val tookMs =
            measureTimeMillis {
                runBlocking { says = DerivedMarks(keeper).of(mapOf(MessageRef(MessageKind.SMS, 1) to 1L)) }
            }

        assertEquals(emptyMap<MessageRef, SortedAs>(), says)
        assertTrue("waited $tookMs ms", tookMs < 2_000)
    }
}
