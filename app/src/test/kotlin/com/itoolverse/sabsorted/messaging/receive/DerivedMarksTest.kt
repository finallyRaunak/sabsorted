package com.itoolverse.sabsorted.messaging.receive

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.db.DatabaseKeeper
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.parser.Reason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DerivedMarksTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val keeper by lazy {
        DatabaseKeeper(
            folder.root,
            folder.newFolder("damaged"),
            FakePhoneState(),
            driver = GuardedDriver(BundledSQLiteDriver()),
        )
    }

    private fun spam(
        id: Long,
        wordRuleIds: String,
    ) = runBlocking {
        val row =
            messageRow(id, placement = MessagePlace.SPAM, wordRuleIds = wordRuleIds, reason = Reason.USER_SPAM_RULE)
        keeper.derived { it.dao().insertRow(row) }
    }

    private fun of(
        vararg ids: Long,
        isOff: Boolean = false,
    ) = runBlocking {
        DerivedMarks(keeper, { isOff }).of(ids.associate { MessageRef(MessageKind.SMS, it) to it * 1_000 })
    }

    @Test
    fun aRuleForASenderIsNotToldAsAWordRule() {
        spam(1, wordRuleIds = "")
        spam(2, wordRuleIds = "7,")

        val says = of(1, 2).mapKeys { it.key.id }

        assertEquals(false, says.getValue(1).isWordSpam)
        assertEquals(true, says.getValue(2).isWordSpam)
    }

    @Test
    fun nothingIsReadInTheReducedState() {
        spam(1, wordRuleIds = "7,")

        assertEquals(emptyMap<MessageRef, SortedAs>(), of(1, isOff = true))
    }
}
