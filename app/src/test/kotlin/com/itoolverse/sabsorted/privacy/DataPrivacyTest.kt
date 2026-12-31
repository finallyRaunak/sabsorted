// The data layer: decisions with a word rule, import, sync, rebuild and search, with each write and each call of
// Android's store failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.decisions.DecisionWorld
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.SpamRule
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.data.sync.IMPORT_WORK
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.sync.WorkImportController
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.messaging.fake.FakeUniqueWork
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.Description
import org.junit.runners.model.Statement

private val MESSAGE = storedSms(address = MARK_NUMBER, body = MARK_ALL)
private val CODE_MESSAGE = storedSms(id = 2, address = MARK_NUMBER, body = MARK_OTP, dateMs = MESSAGE.dateMs + 1)
private val PICTURE =
    storedMms(subject = "$MARK_TEXT $MARK_NAME", parts = listOf(textPart(0, MARK_ALL)), dateMs = MESSAGE.dateMs + 2)

/** The store of the phone answers that a call failed; the app's own never throws past that. */
private fun FakeMessageStore.failWith(trip: Trip) {
    onCall = { runCatching { trip.step() }.onFailure { failNext = 1 } }
}

private fun <T : ExternalResource> T.use(work: (T) -> Unit) =
    apply(
        object : Statement() {
            override fun evaluate() = work(this@use)
        },
        Description.EMPTY,
    ).evaluate()

class DataPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    private fun Trip.step(
        name: String,
        work: suspend () -> Unit,
    ) {
        nextPart()
        watch.leaving(name, mayPass = true) { runBlocking { work() } }
    }

    @Test
    fun `every decision, with a word rule`() =
        watch.sweep(32) { trip ->
            DecisionWorld().use { world ->
                runBlocking {
                    world.seed()
                    world.receive(MESSAGE)
                    world.receive(CODE_MESSAGE, codeProtected = true)
                }
                // Read before anything fails, so that the test's own reading does not end the path.
                val handle = runBlocking { world.handle(MESSAGE.ref) }
                val row = runBlocking { world.rowOf(MESSAGE.ref) }
                world.driver.onStep = { _, _ -> trip.step() }
                world.store.failWith(trip)
                val repo = world.repo
                trip.step("star") {
                    val decided = repo.setStarred(handle, true)
                    watch.look("toString: decided", decided)
                    decided.undo?.let { repo.undo(it) }
                }
                trip.step("move") { repo.moveTo(handle, Category.OFFERS, alsoFuture = true) }
                trip.step("archive") { repo.setArchived(row.chatKey, true) }
                trip.step("bin") {
                    repo.moveToBin(listOf(handle))
                    repo.takeOutOfBin(listOf(handle))
                }
                trip.step("spam") {
                    repo.markSpam(row.chatKey)
                    repo.notSpam(listOf(handle))
                }
                trip.step("block") { repo.setOnList(row.senderKey!!, SenderList.BLOCKED, true) }
                trip.step("mute and pin") {
                    repo.setGroupMuted(row.chatKey, true)
                    repo.setPinned(row.chatKey, true)
                }
                trip.step("word rule") { repo.addWordRule(listOf("zqxwords", MARK_NAME, MARK_CODE)) }
                // The two lists are read with nothing failing: they pass on an error of the database as it is, which
                // names tables and columns and never what is in them.
                trip.isArmed = false
                val rules = mutableListOf<SpamRule>()
                trip.step("rules") {
                    rules += repo.spamRules().first().orEmpty()
                    rules.forEach { watch.look("toString: rule", it) }
                    watch.look("toString: list", repo.listed(SenderList.BLOCKED).first()?.size)
                }
                trip.isArmed = true
                if (!trip.isHit) assertTrue("no rule was added", rules.isNotEmpty())
                trip.step("word rule removed") { rules.forEach { repo.removeSpamRule(it) } }
                if (!trip.isHit) {
                    assertEquals(Category.OFFERS, runBlocking { world.rowOf(MESSAGE.ref) }.category)
                    assertTrue("nothing decided", runBlocking { repo.listed(SenderList.BLOCKED).first() } != null)
                }
            }
        }

    @Test
    fun `import, sync, rebuild and search`() =
        watch.sweep(42) { trip ->
            SyncWorld().use { world ->
                world.store.add(MESSAGE)
                world.store.add(PICTURE)
                world.driver.onStep = { _, _ -> trip.step() }
                world.store.failWith(trip)
                world.beforeSort = { trip.step() }
                trip.step("import") { watch.look("toString: import", world.import.run()) }
                trip.step("arrival") {
                    world.store.add(CODE_MESSAGE)
                    watch.look("toString: sync", world.sync.onMessageStored(CODE_MESSAGE.ref))
                }
                trip.step("sync") {
                    world.store.remove(PICTURE.ref)
                    world.sync.onStoreChanged()
                    world.sync.onAppOpened()
                }
                var rebuilt: PassEnd? = null
                trip.step("rebuild") { rebuilt = world.rebuild.run() }
                trip.step("search") {
                    val search =
                        StoredSearchRepository(world.databases, world.store, world.phone, { OwnNumbers() })
                    listOf(MARK_TEXT, MARK_NUMBER, MARK_NAME, MARK_CODE).forEach {
                        watch.look("toString: search", search.search(it, SearchFilter(), null, 20))
                    }
                }
                trip.isArmed = false
                if (!trip.isHit) {
                    assertEquals(PassEnd.CLEAN, rebuilt)
                    assertTrue("not imported", runBlocking { world.rows() }.any { it.providerId == MESSAGE.ref.id })
                    assertTrue("not sorted on arrival", CODE_MESSAGE.ref in world.sortedRefs)
                }
                trip.step("start") {
                    world.restart()
                    world.startup.run()
                }
            }
        }

    @Test
    fun `the job of the import is told nothing of a message`() {
        val work = FakeUniqueWork()
        val imports = WorkImportController(work)

        imports.start()

        watch.work("import", IMPORT_WORK, work.jobs[IMPORT_WORK])
        imports.resumeNow()
        watch.work("import now", IMPORT_WORK, work.jobs[IMPORT_WORK])
        imports.stop()
        assertTrue(work.jobs.isEmpty())
    }
}
