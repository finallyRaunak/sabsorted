// One file that holds one of every choice a person can make, restored onto an empty phone and onto one that has
// the same messages already: each choice has to be there afterwards.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.run.settingsValues
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.TAB_CATEGORIES
import com.itoolverse.sabsorted.data.settings.Theme
import com.itoolverse.sabsorted.data.settings.UsageConsent
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

private const val STAR = "Made-up star"
private const val ARCHIVED = "Made-up archived line"
private const val KEPT_BESIDE_IT = "Made-up line that stays"
private const val CHAT_FIRST = "Made-up archived chat, first"
private const val CHAT_SECOND = "Made-up archived chat, second"
private const val BINNED = "Made-up binned line"
private const val CORRECTED = "Made-up moved line"
private const val NOT_SPAM = "Made-up line that is not spam"
private const val SPAM = "Made-up line marked as spam"
private const val PINNED = "Made-up pinned chat"
private const val MUTED = "Made-up muted chat"
private const val BY_SENDER = "Made-up line of a moved sender"
private const val TRUSTED = "Made-up line of a trusted sender"
private const val BLOCKED = "Made-up line of a blocked sender"
private const val BY_RULE = "Made-up lottery words"

private class Made(
    val n: Int,
    val sender: Int,
    val body: String,
)

private val MESSAGES =
    listOf(
        Made(1, 1, STAR),
        Made(2, 2, ARCHIVED),
        Made(3, 2, KEPT_BESIDE_IT),
        Made(4, 3, CHAT_FIRST),
        Made(5, 3, CHAT_SECOND),
        Made(6, 4, BINNED),
        Made(7, 5, CORRECTED),
        Made(8, 6, NOT_SPAM),
        Made(9, 7, SPAM),
        Made(10, 8, PINNED),
        Made(11, 9, MUTED),
        Made(12, 10, BY_SENDER),
        Made(13, 11, TRUSTED),
        Made(14, 12, BLOCKED),
        Made(15, 13, BY_RULE),
    )

private fun key(sender: Int) = "${SenderKind.PHONE_NUMBER.name}:${phoneSender(sender)}"

private val NOTES =
    listOf(
        BackupRecord.MessageNote(n = 1, starredAt = TIME, decidedAt = TIME),
        BackupRecord.MessageNote(n = 2, archivedAt = TIME, decidedAt = TIME),
        BackupRecord.MessageNote(n = 4, archivedAt = TIME, decidedAt = TIME),
        BackupRecord.MessageNote(n = 5, archivedAt = TIME, decidedAt = TIME),
        BackupRecord.MessageNote(n = 6, binAt = TIME, decidedAt = TIME),
        BackupRecord.MessageNote(n = 7, correctedCategory = "offers", decidedAt = TIME),
        BackupRecord.MessageNote(n = 8, notSpamAt = TIME, decidedAt = TIME),
        BackupRecord.MessageNote(n = 9, markedSpamAt = TIME, decidedAt = TIME),
    )

private val RULES =
    listOf(
        BackupRecord.ChatNote(key(8), pinnedAt = TIME),
        BackupRecord.ChatNote(key(9), mutedAt = TIME),
        BackupRecord.CorrectionNote(key(10), "offers", createdAt = TIME),
        BackupRecord.SenderNote(key(11), "trusted", createdAt = TIME),
        BackupRecord.SenderNote(key(12), "blocked", createdAt = TIME),
        BackupRecord.SpamNote("words", "lottery", createdAt = TIME),
    )

private val THEIR_ORDER = TAB_CATEGORIES.reversed()

// A file that names the app lock and the usage-data switch beside the settings it may bring.
private val SETTINGS =
    settingsValues(AppSettings(theme = Theme.DARK, signatureOn = true, categoryOrder = THEIR_ORDER))
        .filterKeys { it in setOf("theme", "signature_on", "category_order") } +
        mapOf("app_lock" to "true", "usage_consent" to "GIVEN")

class RestoreEveryChoiceTest {
    @get:Rule
    internal val world = RestoreWorld()

    @Test
    fun onAnEmptyPhoneWithTheSettings() = restored(hasMessages = false, withSettings = true)

    @Test
    fun onAnEmptyPhoneWithoutTheSettings() = restored(hasMessages = false, withSettings = false)

    @Test
    fun onAPhoneWithTheSameMessagesWithTheSettings() = restored(hasMessages = true, withSettings = true)

    @Test
    fun onAPhoneWithTheSameMessagesWithoutTheSettings() = restored(hasMessages = true, withSettings = false)

    private fun restored(
        hasMessages: Boolean,
        withSettings: Boolean,
    ) = world.run {
        sync.phoneState.update { it.copy(appLock = false, usageConsent = UsageConsent.REFUSED) }
        if (hasMessages) {
            MESSAGES.forEach {
                sync.arrive(
                    storedSms(it.n.toLong(), phoneSender(it.sender), it.body, TIME + it.n * 1_000, isRead = true),
                )
            }
        }
        val messages = MESSAGES.map { sms(it.n, it.body, phoneSender(it.sender)) }
        file(*(messages + NOTES + RULES + BackupRecord.Settings(SETTINGS)).toTypedArray())

        restore(withSettings = withSettings)
        sync.rebuild.run()

        assertEquals(OperationState.DONE, state())
        assertEquals(MESSAGES.size, messages().size)
        messageChoices()
        senderChoices(hasMessages)
        settingsAfter(withSettings)
    }

    private suspend fun RestoreWorld.note(body: String): MessageDecisionRow? =
        noteOf(messages().single { it.body == body }.ref)

    private suspend fun RestoreWorld.row(body: String) = sync.rowOf(messages().single { it.body == body }.ref)

    private suspend fun RestoreWorld.messageChoices() {
        assertEquals("star", TIME, note(STAR)?.starredAt)
        assertEquals("archive", MessagePlace.ARCHIVE, row(ARCHIVED).placement)
        assertEquals(MessagePlace.INBOX, row(KEPT_BESIDE_IT).placement)
        val chat = listOf(row(CHAT_FIRST).placement, row(CHAT_SECOND).placement)
        assertEquals("archived chat", List(2) { MessagePlace.ARCHIVE }, chat)
        assertEquals("bin", MessagePlace.BIN, row(BINNED).placement)
        assertNotNull(note(BINNED)?.binAt)
        assertEquals("correction", Category.OFFERS, row(CORRECTED).category)
        assertEquals("not spam", TIME, note(NOT_SPAM)?.notSpamAt)
        assertEquals("spam mark", MessagePlace.SPAM, row(SPAM).placement)
    }

    private suspend fun RestoreWorld.senderChoices(hasMessages: Boolean) {
        val chats =
            sync.user
                .dao()
                .allChatDecisions()
                .associateBy { it.chatKey }
        assertEquals("the made-up key is the app's", key(8), row(PINNED).chatKey)
        assertEquals("pin", TIME, chats[row(PINNED).chatKey]?.pinnedAt)
        assertEquals("mute", TIME, chats[row(MUTED).chatKey]?.mutedAt)
        assertEquals("sender correction", Category.OFFERS to Reason.USER_MOVED_SENDER, row(BY_SENDER).moved())
        val lists =
            sync.user
                .dao()
                .senderRules()
                .filter { it.removedAt == null }
                .map { it.senderKey to it.list }
        assertEquals("trusted", true, row(TRUSTED).senderKey to SenderList.TRUSTED in lists)
        assertEquals("blocked", MessagePlace.BLOCKED, row(BLOCKED).placement)
        val words =
            sync.user
                .dao()
                .spamRules()
                .map { it.ruleType to it.value }
        assertEquals("spam rule", listOf(SpamRuleType.WORDS to "lottery"), words)
        // A message that already showed here is not moved by a rule of a file.
        val place = if (hasMessages) MessagePlace.INBOX else MessagePlace.SPAM
        assertEquals("spam rule acts", place, row(BY_RULE).placement)
    }

    private fun com.itoolverse.sabsorted.data.derived.MessageRow.moved() = category to reason

    private suspend fun RestoreWorld.settingsAfter(isTaken: Boolean) {
        val now = settings.settings.value
        val expected =
            if (isTaken) {
                AppSettings(theme = Theme.DARK, signatureOn = true, categoryOrder = THEIR_ORDER)
            } else {
                AppSettings()
            }
        assertEquals("category order", expected.categoryOrder, now.categoryOrder)
        assertEquals("theme", expected.theme, now.theme)
        assertEquals("signature", expected.signatureOn, now.signatureOn)
        val phone = sync.phoneState.state.first()
        assertEquals("app lock", false, phone.appLock)
        assertEquals("usage data", UsageConsent.REFUSED, phone.usageConsent)
    }
}
