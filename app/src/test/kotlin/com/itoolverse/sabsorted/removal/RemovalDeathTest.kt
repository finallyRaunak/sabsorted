package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.sync.SyncWorld
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val TWIN = "Same made-up line."

/**
 * The process ends before and after each step, and recovery gives the phone of one clean run. [start] is how the
 * removal is asked for.
 */
internal fun everyPoint(
    sync: SyncWorld,
    folder: TemporaryFolder,
    start: suspend (RemovalWorld) -> Unit,
) = runBlocking<Unit> {
    var world = RemovalWorld(sync, folder.newFolder())
    setUp(world)
    world.ending(Int.MAX_VALUE) { start(world) }
    val points = world.points
    val clean = world.picture()
    assertEquals(listOf("2 $TWIN", "3 Made-up line 3."), world.bodies())
    assertTrue("$points", points > 10)
    for (at in 1..points) {
        sync.reset()
        world = RemovalWorld(sync, folder.newFolder())
        setUp(world)
        world.ending(at) { start(world) }
        val left = world.bodies()
        assertTrue("$at: $left", left.containsAll(listOf("2 $TWIN", "3 Made-up line 3.")))

        world.restart()
        // As a start does before the removals: the pass that brings the rows in step with the store.
        sync.sync.onAppOpened()
        world.removal.recover()
        // Where it ended before the work was saved, it is asked for again, as the person would.
        start(world)

        assertEquals("ended at $at", clean, world.picture())
    }
}

// One to remove, with a twin that stays, and one more that stays.
private suspend fun setUp(world: RemovalWorld) {
    world.confirmed()
    val chosen = world.arrive(1, TWIN)
    world.arrive(2, TWIN)
    world.arrive(3)
    world.binned(chosen)
    world.pass(31 * DAY)
}

class RemovalDeathTest {
    @get:Rule(order = 0)
    val sync = SyncWorld()

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    @Test
    fun `an end at any step of Delete forever`() =
        everyPoint(sync, folder) { world ->
            world.now(MessageRef(MessageKind.SMS, 1))?.let { world.removal.deleteForever(listOf(sync.handle(it))) }
        }
}
