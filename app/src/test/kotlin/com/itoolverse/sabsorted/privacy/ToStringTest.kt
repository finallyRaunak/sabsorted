// Every class of the app and of the parser is made with marks in its fields and asked what it says of itself.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.GenericArrayType
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import java.util.jar.JarFile

private const val APP = "com.itoolverse.sabsorted."
private const val PLAIN = "plain"
private const val DEPTH = 3

/**
 * The fields whose value may be said, each with why. Every other field that holds text is taken to hold message
 * text, a number, a code or a name. A new one that may be said has to be named here.
 */
private val MAY_BE_SAID: Map<String, String> =
    mapOf(
        "data.store.Selection.clauses" to "column names and ids; text is passed beside them",
        "data.store.PictureOutboxRow.transactionId" to "the id of one hand-over, made at random",
        "data.user.OperationRow.owner" to "the random id of the process that does the work",
        "data.user.OperationRow.errorCode" to "a fixed word of the code",
        "data.user.DbInfoRow.generationId" to "the random id of a database file",
        "messaging.mms.AttachEnd\$Added.file" to "a file name of ours, made at random",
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
    )

/** Made by a build tool from our classes, and holding no state of a message; and the debug build's experiments. */
private val NOT_OURS = Regex("""(_Impl|_Factory|Hilt_|Dagger|_HiltModules|_GeneratedInjector|_MembersInjector|\.R\$|\.R$|BuildConfig|\.lab\.)""")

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

    /** Classes whose `toString` is one of ours, written or generated. */
    private val speaking =
        classes.filter {
            !it.isInterface && !it.isEnum && !Modifier.isAbstract(it.modifiers) &&
                it.getMethod("toString").declaringClass.name.startsWith(APP)
        }

    @Test
    fun `nothing says what one of its fields holds`() {
        val said =
            speaking.mapNotNull { type ->
                val shown = runCatching { make(type, DEPTH).toString() }
                val text = shown.getOrElse { "cannot be asked: $it" }
                "${type.name}: $text".takeIf { shown.isFailure || marksIn(text).isNotEmpty() }
            }

        assertEquals("", said.joinToString("\n"))
    }

    @Test
    fun `the search sees the classes it is for, and what a generated toString would say`() {
        val names = classes.map { it.name.removePrefix(APP) }.toSet()

        listOf(
            "data.store.NewSms",
            "data.model.StoredMessage",
            "messaging.send.Reply",
            "messaging.alert.NewAlert",
            "parser.SortResult",
            "parser.SenderFacts",
        ).forEach { assertTrue(it, it in names) }
        assertTrue("few classes: ${speaking.size}", speaking.size > 40)
        assertEquals(EVERY_MARK, marksIn(make(Told::class.java, DEPTH).toString()))
    }

    @Test
    fun `no allowed field is left over`() {
        val fields = classes.flatMap { type -> type.declaredFields.map { "${type.name.removePrefix(APP)}.${it.name}" } }

        assertEquals(emptyList<String>(), MAY_BE_SAID.keys.filterNot { it in fields })
    }

    // As a new class that nobody thought about.
    private data class Told(
        val body: String,
        val parties: List<Map<String, Array<CharSequence>>>,
    )

    /** An instance with no constructor run, so that any class can be made with anything in it. */
    private fun make(
        type: Class<*>,
        depth: Int,
    ): Any {
        val made = allocate(type)
        generateSequence(type) { it.superclass }
            .takeWhile { it.name.startsWith(APP) }
            .flatMap { it.declaredFields.asSequence() }
            .filterNot { Modifier.isStatic(it.modifiers) }
            .forEach { field -> set(made, field, depth) }
        return made
    }

    private fun set(
        made: Any,
        field: Field,
        depth: Int,
    ) {
        val name = "${field.declaringClass.name.removePrefix(APP)}.${field.name}"
        field.isAccessible = true
        val value = value(field.genericType, depth - 1, if (name in MAY_BE_SAID) PLAIN else MARK_ALL)
        if (value != null) field.set(made, value)
    }

    @Suppress("CyclomaticComplexMethod") // One line for each kind of field.
    private fun value(
        type: Type,
        depth: Int,
        text: String,
    ): Any? {
        fun inner(at: Int) = value((type as ParameterizedType).actualTypeArguments[at], depth, text)
        if (type is WildcardType) return value(type.upperBounds.first(), depth, text)
        if (type is GenericArrayType) return arrayOfType(type.genericComponentType, depth, text)
        val raw = (if (type is ParameterizedType) type.rawType else type) as? Class<*> ?: return null
        return when {
            raw.isAssignableFrom(String::class.java) && raw != Any::class.java -> text
            raw == StringBuilder::class.java -> StringBuilder(text)
            raw == CharArray::class.java -> text.toCharArray()
            raw == ByteArray::class.java -> text.toByteArray()
            raw == File::class.java -> File(text)
            raw.isPrimitive -> null
            raw.isArray -> arrayOfType(raw.componentType!!, depth, text)
            raw.isEnum -> raw.enumConstants!!.first()
            raw == Any::class.java -> text
            type is ParameterizedType && List::class.java.isAssignableFrom(raw) -> listOfNotNull(inner(0))
            type is ParameterizedType && Set::class.java.isAssignableFrom(raw) -> setOfNotNull(inner(0))
            type is ParameterizedType && Map::class.java.isAssignableFrom(raw) -> mapOf(inner(0) to inner(1))
            type is ParameterizedType && raw == Pair::class.java -> inner(0) to inner(1)
            raw.name.startsWith(APP) && depth > 0 -> concrete(raw)?.let { make(it, depth) }
            else -> null
        }
    }

    private fun arrayOfType(
        component: Type,
        depth: Int,
        text: String,
    ): Any? {
        val raw = (if (component is ParameterizedType) component.rawType else component) as? Class<*> ?: return null
        val one = value(component, depth, text) ?: return null
        return java.lang.reflect.Array.newInstance(raw, 1).also { java.lang.reflect.Array.set(it, 0, one) }
    }

    private fun concrete(type: Class<*>): Class<*>? =
        if (!type.isInterface && !Modifier.isAbstract(type.modifiers)) {
            type
        } else {
            classes.firstOrNull {
                type.isAssignableFrom(it) && !it.isInterface && !Modifier.isAbstract(it.modifiers) && !it.isAnonymousClass
            }
        }

    private fun allocate(type: Class<*>): Any {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val the = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return checkNotNull(unsafe.getMethod("allocateInstance", Class::class.java).invoke(the, type))
    }
}
