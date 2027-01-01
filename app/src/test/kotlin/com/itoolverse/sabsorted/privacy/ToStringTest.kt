// Every class of the app and of the parser that says something of itself is made with marks in its fields and asked.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.util.jar.JarFile

private const val APP = "com.itoolverse.sabsorted."

/**
 * The fields whose value may be said, each with why. Every other field that holds text is taken to hold message
 * text, a number, a code or a name. A new one that may be said has to be named here.
 */
private val MAY_BE_SAID: Map<String, String> =
    mapOf(
        "data.store.Selection.clauses" to "column names and ids; text is passed beside them",
        "data.store.PictureOutboxRow.transactionId" to
            "the tr_id of a row in the outbox: made at random for ours, and a protocol id, not content, for others",
        "data.user.OperationRow.owner" to "the random id of the process that does the work",
        "data.user.OperationRow.errorCode" to "a fixed word of the code",
        "data.user.DbInfoRow.generationId" to "the random id of a database file",
        "messaging.mms.AttachEnd\$Added.file" to "a file name of ours, made at random",
        "messaging.send.SendProblem.code" to "Android's result code of a send, a number of its own",
        "messaging.send.HandedIn.id" to "a keyed hash",
        "messaging.send.HandedIn.chat" to "a keyed hash",
        "messaging.send.HandedIn.pending" to "a keyed hash",
        "messaging.alert.AlertKey\$Held.fileId" to "the random id of a held file",
        "messaging.alert.AlertKey\$LastCopy.id" to "a random id",
        "messaging.alert.AlertTap.tag" to "an alert's tag: ids and times",
        "messaging.alert.AlertWant.tag" to "an alert's tag: ids and times",
        "messaging.alert.Posting.tag" to "an alert's tag, or a group header's: ids, times and a keyed hash",
        "messaging.alert.Counted.tag" to "an alert's tag: ids and times",
        "messaging.alert.Board\$InHand.tag" to "an alert's tag: ids and times",
        "messaging.alert.Board\$InHand.group" to "a keyed hash of the chat",
        "backup.xml.XmlLimits.addresses" to "how many addresses are read at most, a fixed number",
    )

/** The fields that no value can be made for, each with why nothing of a message can be said through it. */
private val NOT_FILLED: Map<String, String> =
    mapOf(
        "backup.ContentBytes.source" to
            "a way to open the bytes of a part; it is a function and holds no text of its own",
        "data.store.AndroidPhoneFacts.context" to "Android's own context of the app, which holds no message",
        "data.store.AndroidPhoneFacts.dispatcher" to "where work runs; it holds nothing of a message",
        "messaging.send.OutsideIntent.extra" to "a function; a function says nothing of what it reads",
        "messaging.send.OutsideIntent.addressOf" to "a function; a function says nothing of what it reads",
    )

/** Made by a build tool from our classes, and holding no state of a message; and the debug build's experiments. */
private val NOT_OURS =
    Regex(
        listOf("_Impl", "_Factory", "Hilt_", "Dagger", "_HiltModules", "_GeneratedInjector", "_MembersInjector")
            .plus(listOf("""\.R\$""", """\.R$""", "BuildConfig", """\.lab\."""))
            .joinToString("|"),
    )

class ToStringTest {
    private val classes: List<Class<*>> =
        listOf(MessageRef::class.java, MessageSorter::class.java)
            .flatMap(::namesBeside)
            .filter { it.startsWith(APP) && !NOT_OURS.containsMatchIn(it) }
            .map { Class.forName(it, false, javaClass.classLoader) }
            .filterNot { it.isSynthetic }

    private fun namesBeside(anchor: Class<*>): List<String> {
        val source = File(checkNotNull(anchor.protectionDomain).codeSource.location.toURI())
        val paths =
            if (source.isDirectory) {
                source.walkTopDown().map { it.relativeTo(source).invariantSeparatorsPath }.toList()
            } else {
                JarFile(source).use { jar -> jar.entries().toList().map { it.name } }
            }
        return paths.filter { it.endsWith(".class") }.map { it.removeSuffix(".class").replace('/', '.') }
    }

    /** Classes whose `toString` is one of ours, written or generated, and our errors, which say their message. */
    private val speaking =
        classes.filter { type ->
            !type.isInterface && !type.isEnum && !Modifier.isAbstract(type.modifiers) &&
                (
                    Throwable::class.java.isAssignableFrom(type) ||
                        type
                            .getMethod("toString")
                            .declaringClass.name
                            .startsWith(APP)
                )
        }

    /** What [type] says of itself with marks in all but [plain]; [unfilled] takes what got no value. */
    private fun said(
        type: Class<*>,
        plain: Set<String>,
        unfilled: MutableSet<String>,
    ): String {
        val filler = Filler({ classes }, plain, unfilled)
        return runCatching {
            if (Throwable::class.java.isAssignableFrom(type)) filler.thrown(type) else filler.make(type).toString()
        }.getOrElse { "cannot be asked: ${it.javaClass.name} $MARK_ALL" }
    }

    @Test
    fun `nothing says what one of its fields holds`() {
        val unfilled = mutableSetOf<String>()

        val said =
            speaking.mapNotNull { type ->
                val text = said(type, MAY_BE_SAID.keys, unfilled)
                "${type.name}: $text".takeIf { marksIn(text).isNotEmpty() }
            }

        assertEquals("", said.joinToString("\n"))
        assertEquals("fields that got no value", "", (unfilled - NOT_FILLED.keys).joinToString("\n"))
        assertEquals("not needed in NOT_FILLED", emptySet<String>(), NOT_FILLED.keys - unfilled)
    }

    @Test
    fun `each allowed field is needed`() {
        val unneeded =
            MAY_BE_SAID.keys.filter { field ->
                speaking.none { type ->
                    marksIn(said(type, MAY_BE_SAID.keys - field, mutableSetOf())).isNotEmpty()
                }
            }

        assertEquals(emptyList<String>(), unneeded)
    }

    @Test
    fun `the search sees the classes it is for, and what a new class would say`() {
        val names = classes.map { it.name.removePrefix(APP) }.toSet()

        listOf(
            "data.store.NewSms",
            "data.model.StoredMessage",
            "messaging.send.Reply",
            "messaging.alert.NewAlert",
            "parser.SortResult",
            "parser.SenderFacts",
            "data.repository.ListUnavailable",
        ).forEach { assertTrue(it, it in names) }
        assertTrue("few classes: ${speaking.size}", speaking.size > 40)
        val unfilled = mutableSetOf<String>()
        listOf(Told::class.java, Numbered::class.java, Refused::class.java).forEach {
            assertTrue(it.name, marksIn(said(it, emptySet(), unfilled)).isNotEmpty())
        }
        assertEquals(EVERY_MARK, marksIn(said(Told::class.java, emptySet(), unfilled)))
        assertTrue(marksIn("to 74926, body zqxj").containsAll(listOf(Mark.NUMBER, Mark.TEXT)))
        said(Deaf::class.java, emptySet(), unfilled)
        assertEquals(1, unfilled.size)
    }

    // As new classes that nobody thought about.
    private data class Told<T : CharSequence>(
        val body: T,
        val parties: List<Map<String, Array<CharSequence>>>,
        val all: Collection<String>,
        val later: Lazy<String>,
        val pair: Pair<Iterable<String>, Any>,
    )

    private data class Numbered(
        val code: Int,
    )

    private class Refused(
        number: String,
    ) : IllegalStateException("cannot send to $number")

    private data class Deaf(
        val unmade: Thread,
    )
}
