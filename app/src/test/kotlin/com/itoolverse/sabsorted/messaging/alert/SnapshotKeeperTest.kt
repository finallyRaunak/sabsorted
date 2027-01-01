package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.actingKey
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.PhoneStateUnavailable
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.SettingsUnavailable
import com.itoolverse.sabsorted.data.store.anyAbroadOf
import com.itoolverse.sabsorted.data.user.ChatDecisionRow
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64

private const val ONE = "BUSINESS_HEADER:MADEUP"
private const val TWO = "PHONE_NUMBER:+910000000001"
private const val GROUP = "PHONE_NUMBER:+910000000001\nPHONE_NUMBER:+910000000002"

class SnapshotKeeperTest {
    private val owing = CoroutineScope(SupervisorJob())

    private class Settings : SettingsRepository {
        var now = AppSettings()
        var readable = true
        override val settings = flow { if (readable) emit(now) else throw SettingsUnavailable() }

        override suspend fun update(change: (AppSettings) -> AppSettings): Boolean {
            now = change(now)
            return true
        }
    }

    private class Phone : PhoneStateRepository {
        var now = PhoneState()
        var readable = true
        override val state = flow { if (readable) emit(now) else throw PhoneStateUnavailable() }

        override suspend fun update(change: (PhoneState) -> PhoneState): Boolean {
            now = change(now)
            return true
        }
    }

    @get:Rule val databases = TestDatabases()

    @get:Rule val folder = TemporaryFolder()

    private val open = OpenDatabases({ databases.user }, { databases.derived })
    private val settings = Settings()
    private val phone = Phone()
    private val file = FakeAlertStateFile()
    private var told: Map<Int, String?>? = emptyMap()
    private val keeper = SnapshotKeeper(file, open, settings, phone, owing) { told }

    private val dao get() = databases.user.dao()

    @Before
    fun info() =
        runBlocking {
            dao.putInfo(DbInfoRow(generationId = "made-up", lastChange = 0, importedAt = null, derivedLostAt = null))
        }

    private suspend fun list(
        key: String,
        list: SenderList,
        removedAt: Long? = null,
    ) = dao.upsertSenderRule(SenderRuleRow(key, list, 1, removedAt, 1))

    private suspend fun spamRule(
        type: SpamRuleType,
        value: String,
        removedAt: Long? = null,
    ) = dao.upsertSpamRule(SpamRuleRow(0, type, value, 1, removedAt, 1))

    @Test
    fun theFileIsBuiltFromTheDecisionsAndSettings() =
        runBlocking {
            list(ONE, SenderList.BLOCKED)
            list(TWO, SenderList.TRUSTED)
            list(TWO, SenderList.MUTED)
            list("removed", SenderList.BLOCKED, removedAt = 2)
            list("not-spam", SenderList.NOT_SPAM)
            spamRule(SpamRuleType.SENDER, ONE)
            spamRule(SpamRuleType.SENDER, "removed", removedAt = 2)
            spamRule(SpamRuleType.WORDS, "made-up words")
            dao.upsertChatDecision(ChatDecisionRow(GROUP, null, 5, 1))
            dao.upsertChatDecision(ChatDecisionRow("pinned", 5, null, 1))
            settings.now = AppSettings(copyCodesAutomatically = true, hideOnLockScreen = false)
            phone.now = PhoneState(simCountries = mapOf(2 to "GB"), appLock = true)
            told = mapOf(1 to "IN", 2 to "IN")

            assertTrue(keeper.refresh())

            assertEquals(
                AlertState(
                    blocked = setOf(ONE),
                    muted = setOf(TWO),
                    trusted = setOf(TWO),
                    spam = setOf(ONE),
                    mutedGroups = setOf(GROUP),
                    simCountries = mapOf(1 to "IN", 2 to "GB"),
                    privacy = AlertPrivacy(true, false, true, false, true),
                ),
                file.state,
            )
        }

    // A word rule quotes what messages say.
    @Test
    fun theFileNeverHoldsTheWordsOfARule() =
        runBlocking {
            spamRule(SpamRuleType.WORDS, "made-up words")
            list(ONE, SenderList.BLOCKED)
            val path = folder.root.resolve("alert_state")

            SnapshotKeeper(StoredAlertStateFile(path), open, settings, phone, owing) { told }.refresh()

            val held = String(Base64.getDecoder().decode(path.readText().substringAfterLast('\n')))
            assertTrue("the sender is there", "MADEUP" in held)
            assertFalse("the words are not", "made-up words" in held)
        }

    @Test
    fun theFileStaysWhenTheDecisionsCannotBeRead() =
        runBlocking {
            val before = AlertState(blocked = setOf(ONE))
            val breaks =
                listOf<Pair<() -> Unit, () -> Unit>>(
                    { open.userThere = false } to { open.userThere = true },
                )

            for ((breakIt, mend) in breaks) {
                file.state = before
                breakIt()
                assertFalse(keeper.refresh())
                assertEquals(before, file.state)
                mend()
            }
        }

    @Test
    fun theListsFollowWhileTheSettingsCannotBeRead() =
        runBlocking {
            list(ONE, SenderList.BLOCKED)
            val kept = AlertPrivacy(false, false, true, true, false)
            val breaks =
                listOf<Pair<() -> Unit, () -> Unit>>(
                    { settings.readable = false } to { settings.readable = true },
                    { phone.readable = false } to { phone.readable = true },
                )

            for ((breakIt, mend) in breaks) {
                breakIt()
                file.state = AlertState(privacy = kept)
                assertTrue(keeper.refresh())
                assertEquals(setOf(ONE), file.state?.blocked)
                val unread =
                    if (settings.readable) {
                        AlertPrivacy(appLock = false, hideOnLockScreen = true)
                    } else {
                        kept
                    }
                assertEquals(unread, file.state?.privacy)
                mend()
            }
        }

    @Test
    fun withNoFileWhatCannotBeReadIsTheStrictest() =
        runBlocking {
            settings.readable = false
            phone.readable = false

            assertTrue(keeper.refresh())

            assertEquals((null as AlertState?).privacy(), file.state?.privacy)
        }

    @Test
    fun countriesAreMergedForEachSim() =
        runBlocking {
            file.state = AlertState(simCountries = mapOf(1 to "GB", 2 to "GB", 3 to "AE"))
            told = mapOf(1 to null, 2 to "US")
            phone.now = PhoneState(simCountries = mapOf(2 to "IN"))

            keeper.refresh()

            assertEquals(mapOf(1 to "GB", 2 to "IN", 3 to "AE"), file.state?.simCountries)
            assertEquals(true, file.state?.anyAbroad)
        }

    @Test
    fun aSimThatLeftNoLongerCountsAsAbroad() =
        runBlocking {
            file.state = AlertState(simCountries = mapOf(3 to "GB"))
            told = null
            keeper.refresh()
            assertEquals(true, file.state?.anyAbroad)

            told = mapOf(1 to "IN")
            keeper.refresh()

            assertEquals(false, file.state?.anyAbroad)
        }

    // The lists of the app say which keys act by one rule, and the alert by the same.
    @Test
    fun theKeyThatActsIsThatOfTheLists() =
        runBlocking {
            val formatter = FakePhone()
            val keys = KeyMaker(formatter, OwnNumbers())
            val senders = listOf("0000000001", "+910000000001", "+15550000001", "56161", "made-up@example.com")
            val toldChoices =
                listOf(
                    mapOf(1 to "IN", 2 to "IN"),
                    mapOf(1 to "IN", 2 to "GB"),
                    mapOf(2 to "GB"),
                    mapOf(1 to null, 2 to "GB"),
                    mapOf(1 to null, 2 to "IN"),
                )
            val setChoices = listOf(emptyMap(), mapOf(1 to "IN"), mapOf(2 to "IN"))

            for (sims in toldChoices) {
                for (set in setChoices) {
                    file.state = null
                    told = sims
                    phone.now = PhoneState(simCountries = set)
                    keeper.refresh()
                    val state = checkNotNull(file.state)
                    val lists =
                        DecisionSnapshot(
                            0,
                            emptyList(),
                            emptyList(),
                            emptyList(),
                            null,
                            anyAbroadOf(sims.values.toList()) == true,
                        )
                    for (sender in senders) {
                        for (subId in listOf(1, 2, 3, null)) {
                            val country = subId?.let { set[it] ?: sims[it] }
                            val key = checkNotNull(keys.senderKey(sender, country))
                            val row = messageRow(1, senderKey = key.value, keyAssumed = key.assumed)

                            val own = state.senderKeyOf(sender, subId, formatter)

                            assertEquals("$sims $set $subId $sender", actingKey(row, lists), own)
                        }
                    }
                }
            }
        }

    // At a start the SIMs may not be loaded yet.
    @Test
    fun anEmptyListOfSimsIsNoAnswer() =
        runBlocking {
            for (abroad in listOf(true, false)) {
                file.state = AlertState(simCountries = mapOf(1 to "IN"), anyAbroad = abroad)
                told = emptyMap()

                keeper.refresh()

                assertEquals(abroad, file.state?.anyAbroad)
            }
        }

    @Test
    fun withNoFileAndNoAnswerOfTheSimsOneMayBeAbroad() =
        runBlocking {
            for (answer in listOf(null, emptyMap<Int, String?>())) {
                file.state = null
                told = answer

                keeper.refresh()

                assertEquals(true, file.state?.anyAbroad)
            }
        }

    @Test
    fun aSimThatNoLongerSaysIndiaIsNotTakenForItWhileASimIsAbroad() =
        runBlocking {
            val formatter = FakePhone()
            list("PHONE_NUMBER:+910000000001", SenderList.BLOCKED)
            told = mapOf(1 to "IN", 2 to "GB")
            keeper.refresh()
            told = mapOf(1 to null, 2 to "GB")

            keeper.refresh()

            val state = checkNotNull(file.state)
            assertEquals(mapOf(2 to "GB"), state.simCountries)
            val key = checkNotNull(KeyMaker(formatter, OwnNumbers()).senderKey("0000000001", null))
            val row = messageRow(1, senderKey = key.value, keyAssumed = key.assumed)
            val lists = DecisionSnapshot(0, emptyList(), emptyList(), emptyList(), null, anyAbroad = true)
            val own = state.senderKeyOf("0000000001", 1, formatter)
            assertEquals(actingKey(row, lists), own)
            assertEquals(AlertWay.SOUND, decide(state, own, null, isCode = true, isRepeat = false))
        }

    @Test
    fun aSimWithoutACountryKeepsIndiaWhereSetOrNoSimIsAbroad() =
        runBlocking {
            file.state = AlertState(simCountries = mapOf(1 to "IN", 2 to "IN"))
            told = mapOf(1 to null, 2 to null)
            phone.now = PhoneState(simCountries = mapOf(2 to "IN"))

            keeper.refresh()

            assertEquals(mapOf(1 to "IN", 2 to "IN"), file.state?.simCountries)

            told = mapOf(1 to null, 2 to null, 3 to "GB")
            keeper.refresh()

            assertEquals(mapOf(2 to "IN", 3 to "GB"), file.state?.simCountries)
        }

    @Test
    fun aLouderChangeIsNotSavedWhileTheQuietFileStays() =
        runBlocking {
            list(ONE, SenderList.BLOCKED)
            keeper.refresh()
            file.writes = false
            file.deletes = false
            var written = false

            val saved =
                keeper.around(AlertChange.onList(ONE, SenderList.BLOCKED, listed = false)) {
                    written = true
                    true
                }

            assertFalse(saved)
            assertFalse(written)
        }

    @Test
    fun aFileThatCannotBeReadGoesBeforeALouderChange() =
        runBlocking {
            val path = folder.root.resolve("alert_state")
            val real = SnapshotKeeper(StoredAlertStateFile(path), open, settings, phone, owing) { told }
            real.refresh()
            assertTrue(path.setReadable(false))
            var thereAtTheWrite = true

            real.around(AlertChange.undo()) {
                thereAtTheWrite = path.exists()
                true
            }

            assertFalse(thereAtTheWrite)
        }

    @Test
    fun countriesAreKeptWhileTheSimsCannotBeAsked() =
        runBlocking {
            file.state = AlertState(simCountries = mapOf(1 to "GB"))
            told = null

            keeper.refresh()

            assertEquals(mapOf(1 to "GB"), file.state?.simCountries)
        }

    @Test
    fun aQuieterChangeWritesTheDatabaseFirst() =
        runBlocking {
            keeper.refresh()
            var atTheWrite: AlertState? = null

            val saved =
                keeper.around(AlertChange.onList(ONE, SenderList.BLOCKED, listed = true)) {
                    atTheWrite = file.state
                    list(ONE, SenderList.BLOCKED)
                    true
                }

            assertTrue(saved)
            assertEquals(emptySet<String>(), atTheWrite?.blocked)
            assertEquals(setOf(ONE), file.state?.blocked)
        }

    @Test
    fun aLouderChangeWritesTheFileFirst() =
        runBlocking {
            list(ONE, SenderList.BLOCKED)
            list(ONE, SenderList.MUTED)
            list(ONE, SenderList.TRUSTED)
            spamRule(SpamRuleType.SENDER, ONE)
            dao.upsertChatDecision(ChatDecisionRow(GROUP, null, 5, 1))
            keeper.refresh()
            val full = checkNotNull(file.state)
            val louder =
                listOf(
                    AlertChange.onList(ONE, SenderList.BLOCKED, listed = false) to full.copy(blocked = emptySet()),
                    AlertChange.onList(ONE, SenderList.MUTED, listed = false) to full.copy(muted = emptySet()),
                    AlertChange.groupMuted(GROUP, muted = false) to full.copy(mutedGroups = emptySet()),
                    AlertChange.spamRuleRemoved(ONE) to full.copy(spam = emptySet()),
                    AlertChange.notSpam() to full.copy(spam = emptySet()),
                    AlertChange.undo() to
                        full.copy(
                            blocked = emptySet(),
                            muted = emptySet(),
                            spam = emptySet(),
                            mutedGroups = emptySet(),
                        ),
                )

            for ((change, expected) in louder) {
                var atTheWrite: AlertState? = null
                keeper.around(change) {
                    atTheWrite = file.state
                    false
                }
                assertEquals(expected, atTheWrite)
                assertEquals("put back", full, file.state)
            }
        }

    @Test
    fun trustingLiftsTheBlockAndCountsAtOnce() =
        runBlocking {
            list(ONE, SenderList.BLOCKED)
            keeper.refresh()
            var atTheWrite: AlertState? = null

            keeper.around(AlertChange.onList(ONE, SenderList.TRUSTED, listed = true)) {
                atTheWrite = file.state
                false
            }

            assertEquals(emptySet<String>(), atTheWrite?.blocked)
            assertEquals(setOf(ONE), atTheWrite?.trusted)
        }

    @Test
    fun hidingMoreGoesToTheFileFirstAndShowingMoreLast() =
        runBlocking {
            keeper.refresh()
            var atTheWrite: AlertPrivacy? = null
            val more = AppSettings(copyCodesAutomatically = true, copyCodesWhileLocked = true, hideOnLockScreen = false)
            val show: suspend () -> Boolean = {
                atTheWrite = file.state?.privacy
                settings.update { more }
            }

            keeper.around(AlertChange.settings(more), show)

            assertEquals("showing more waits", AlertState().privacy, atTheWrite)
            assertEquals(AlertPrivacy(false, false, true, true, true), file.state?.privacy)

            keeper.around(AlertChange.settings(AppSettings(copyButtonInAlerts = false))) {
                atTheWrite = file.state?.privacy
                false
            }

            assertEquals("hiding more goes first", AlertPrivacy(false, true, false, false, false), atTheWrite)
            assertEquals("put back", AlertPrivacy(false, false, true, true, true), file.state?.privacy)
        }

    @Test
    fun appLockOnGoesToTheFileFirstAndOffLast() =
        runBlocking {
            keeper.refresh()
            val seen = mutableListOf<Boolean?>()

            for (lock in listOf(true, false)) {
                keeper.around(AlertChange.appLock(lock)) {
                    seen += file.state?.privacy?.appLock
                    phone.update { it.copy(appLock = lock) }
                }
                seen += file.state?.privacy?.appLock
            }

            assertEquals(listOf(true, true, true, false), seen)
        }

    @Test
    fun aWriteThatThrowsIsPutBackAndPassedOn() =
        runBlocking {
            list(ONE, SenderList.BLOCKED)
            keeper.refresh()

            val thrown =
                runCatching {
                    keeper.around(AlertChange.undo()) { throw IllegalStateException("made-up") }
                }.exceptionOrNull()

            assertTrue(thrown is IllegalStateException)
            assertEquals(setOf(ONE), file.state?.blocked)
        }

    @Test
    fun aFileThatCannotTakeTheLouderStateGoes() =
        runBlocking {
            list(ONE, SenderList.BLOCKED)
            keeper.refresh()
            file.writes = false
            var atTheWrite: AlertState? = AlertState()

            keeper.around(AlertChange.onList(ONE, SenderList.BLOCKED, listed = false)) {
                atTheWrite = file.state
                true
            }

            assertNull(atTheWrite)
        }

    @Test
    fun aMissingFileStaysMissingUntilTheWriteIsDone() =
        runBlocking {
            var atTheWrite: AlertState? = AlertState()

            keeper.around(AlertChange.undo()) {
                atTheWrite = file.state
                true
            }

            assertNull(atTheWrite)
            assertEquals(AlertState(anyAbroad = true), file.state)
        }
}
