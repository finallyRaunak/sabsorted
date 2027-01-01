package com.itoolverse.sabsorted.lab.parts

import com.itoolverse.sabsorted.backup.run.BackupPlaces
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

private interface Part {
    fun yes(text: String): Boolean

    fun number(): Long

    fun name(): String?

    fun nothing()

    fun fails(error: Throwable): Boolean

    fun withDefault(value: Int = 7): Int

    suspend fun later(value: Int): Int
}

/** Answers every call with the checked exception Android gives for a file that is gone. */
private class NoFile : InvocationHandler {
    override fun invoke(
        proxy: Any,
        method: Method,
        args: Array<out Any?>?,
    ): Any? = throw FileNotFoundException("made up")
}

private class RealPart(
    private val events: MutableList<String>,
) : Part {
    override fun yes(text: String): Boolean = true.also { events += "yes" }

    override fun number(): Long = 5L.also { events += "number" }

    override fun name(): String = "real".also { events += "name" }

    override fun nothing() {
        events += "nothing"
    }

    override fun fails(error: Throwable): Boolean {
        events += "fails"
        throw error
    }

    override fun withDefault(value: Int): Int = value

    override suspend fun later(value: Int): Int {
        delay(1)
        events += "later"
        return value + 1
    }

    override fun toString() = "the real part"

    override fun hashCode() = 42

    override fun equals(other: Any?) = this === other
}

class CountingWrapperTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val events = mutableListOf<String>()
    private val real = RealPart(events)

    private fun file(name: String) = File(folder.root, name)

    private fun wrapper() =
        CountingWrapper(folder.root, kill = { events += "killed" }, sleep = { events += "slept $it" })

    private fun part(wrapper: CountingWrapper = wrapper()): Part = wrapper.wrapped(Part::class.java, real)

    private fun plan(vararg lines: String) = file("plan").writeText(lines.joinToString("\n", postfix = "\n"))

    @Test
    fun `a part that is no interface is left as it is`() {
        val part = RealPart(events)

        assertSame(part, wrapper().wrapped(RealPart::class.java, part))
    }

    @Test
    fun `without a plan it only counts`() {
        val wrapper = wrapper()
        val part = part(wrapper)

        assertTrue(part.yes("made up"))
        assertTrue(part.yes("made up"))
        assertEquals(5L, part.number())

        assertEquals(mapOf("Part.yes" to 2, "Part.number" to 1), wrapper.counts())
        assertEquals(
            emptyList<String>(),
            folder.root
                .list()
                .orEmpty()
                .toList(),
        )
    }

    @Test
    fun `with the record file every call is written by its name alone`() {
        file("record").createNewFile()
        val part = part()

        part.yes("a made-up text that must not show")
        part.name()
        part.yes("again")

        assertEquals("Part.yes\nPart.name\nPart.yes\n", file("calls").readText())
    }

    @Test
    fun `ends before the nth call, the part not reached`() {
        plan("before Part.yes 2")
        val part = part()

        part.yes("one")
        part.number()
        part.yes("two")

        assertEquals(listOf("yes", "number", "killed", "yes"), events)
        assertEquals("before Part.yes 2\n", file("done").readText())
    }

    @Test
    fun `ends after the call`() {
        plan("after Part.nothing 1")

        part().nothing()

        assertEquals(listOf("nothing", "killed"), events)
    }

    @Test
    fun `ends after a call that threw`() {
        plan("after Part.fails 1")
        val error = IllegalStateException("made up")

        assertSame(error, assertThrows(IllegalStateException::class.java) { part().fails(error) })
        assertEquals(listOf("fails", "killed"), events)
    }

    @Test
    fun `a failed call throws and the part is not reached`() {
        plan("fail Part.number 1")
        val part = part()

        assertThrows(LabFault::class.java) { part.number() }
        assertEquals(emptyList<String>(), events)
        assertEquals(5L, part.number())
    }

    @Test
    fun `a refused call answers nothing and the part is not reached`() {
        plan("false Part.yes 1", "false Part.number 1", "false Part.name 1", "false Part.nothing 1")
        val part = part()

        assertFalse(part.yes("made up"))
        assertEquals(0L, part.number())
        assertNull(part.name())
        part.nothing()

        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun `waits and then calls`() {
        plan("wait Part.yes 1 250")

        assertTrue(part().yes("made up"))

        assertEquals(listOf("slept 250", "yes"), events)
    }

    @Test
    fun `a plan is used once, then removed`() {
        plan("fail Part.number 1")
        val first = wrapper()

        assertFalse(file("plan").exists())
        assertThrows(LabFault::class.java) { part(first).number() }
        assertEquals(5L, part().number())
    }

    @Test
    fun `a plan with a line that says nothing is left out whole and noted`() {
        plan("fail Part.number 1", "stop everything")

        assertEquals(5L, part().number())

        assertEquals("bad plan\n", file("done").readText())
        assertFalse(file("plan").exists())
    }

    @Test
    fun `an error goes through as it was thrown`() {
        val errors = listOf(SecurityException("made up"), OutOfMemoryError("made up"))

        errors.forEach { error ->
            assertSame(error, assertThrows(Throwable::class.java) { part().fails(error) })
        }
    }

    @Test
    fun `a function that suspends goes on`() {
        val wrapper = wrapper()

        assertEquals(3, runBlocking { part(wrapper).later(2) })
        assertEquals(mapOf("Part.later" to 1), wrapper.counts())
    }

    @Test
    fun `a default value goes to the part`() {
        assertEquals(7, part().withDefault())
    }

    @Test
    fun `equals, hashCode and toString are the part's own and are not counted`() {
        val wrapper = wrapper()
        val part = part(wrapper)

        assertEquals("the real part", part.toString())
        assertEquals(42, part.hashCode())
        assertEquals(part, part)
        assertEquals(part, wrapper.wrapped(Part::class.java, real))
        assertNotEquals(part, RealPart(events))
        assertEquals(emptyMap<String, Int>(), wrapper.counts())
    }

    @Test
    fun `a file that is not there is said as Android says it, as the app tells it apart`() {
        val type = BackupPlaces::class.java
        val gone = Proxy.newProxyInstance(type.classLoader, arrayOf(type), NoFile()) as BackupPlaces
        val wrapped = CountingWrapper(folder.newFolder(), kill = {}).wrapped(type, gone)

        assertThrows(FileNotFoundException::class.java) { wrapped.open("made-up") }
        assertThrows(FileNotFoundException::class.java) { wrapped.write("made-up") }
    }
}
