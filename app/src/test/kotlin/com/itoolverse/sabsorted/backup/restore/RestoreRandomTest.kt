// Random phones and files, ended at random places, with messages arriving in between. The seed is printed.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.OperationState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val ROUNDS = 25
private const val KINDS = 6
private const val MOST = 4

class RestoreRandomTest {
    @get:Rule
    internal val world = RestoreWorld()

    private var nextId = 1L

    private fun body(kind: Int) = "Made-up message $kind"

    private fun RestoreWorld.addToPhone(body: String) = sync.store.add(storedSms(nextId++, body = body, dateMs = TIME))

    @Test
    fun everyMessageIsThereAsOftenAsTheLargerSideHadIt() =
        world.run {
            val seed = System.nanoTime()
            println("restore seed $seed")
            val random = Random(seed)
            repeat(ROUNDS) { round ->
                sync.reset()
                adding = FakeAddingStore(sync.store) { sync.phone.ready }
                restart()
                val onPhone = List(KINDS) { random.nextInt(MOST) }
                val inFile = List(KINDS) { random.nextInt(MOST) }
                onPhone.forEachIndexed { kind, count -> repeat(count) { addToPhone(body(kind)) } }
                val bodies = inFile.flatMapIndexed { kind, count -> List(count) { body(kind) } }.shuffled(random)
                val records = bodies.mapIndexed { at, text -> sms(at + 1, text, date = TIME, box = FileBox.INBOX) }
                val stars = records.indices.filter { random.nextInt(MOST) == 0 }
                file(*(records + stars.map { BackupRecord.MessageNote(n = it + 1, starredAt = TIME) }).toTypedArray())
                check(engine.begin(look(), withSettings = false))
                var arrivals = 0
                repeat(random.nextInt(MOST)) {
                    adding.dieAt = adding.steps + 1 + random.nextInt(bodies.size * 2 + 2)
                    runCatching { engine.goOn() }
                    adding.dieAt = Int.MAX_VALUE
                    restart()
                    addToPhone("Made-up arrival ${arrivals++}")
                }

                engine.goOn()

                val told = "seed $seed, round $round"
                assertEquals(told, OperationState.DONE, state())
                val found = messages().groupingBy { it.body }.eachCount()
                val wanted =
                    (0 until KINDS).associate { body(it) to maxOf(onPhone[it], inFile[it]) }.filterValues { it > 0 } +
                        (0 until arrivals).associate { "Made-up arrival $it" to 1 }
                assertEquals(told, wanted, found)
                assertEquals(told, 0, messages().count { it.box != MessageBox.INBOX })
                assertEquals(told, 0, counts().toAdd)
            }
        }
}
