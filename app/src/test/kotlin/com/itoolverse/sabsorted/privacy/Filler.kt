// Values with marks in them for any type, so that whatever takes or holds text is given some.

package com.itoolverse.sabsorted.privacy

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.GenericArrayType
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.TypeVariable
import java.lang.reflect.WildcardType
import java.time.Instant
import java.time.YearMonth

private const val APP = "com.itoolverse.sabsorted."
private const val PLAIN = "plain"
private const val DEPTH = 6

/** A number so named may be a code or a phone number. */
private val TELLING = Regex("(?i)code|otp|number|address|phone|amount")

/**
 * [classes] are those of the app, for an interface to be given one of. A field named in [plain] is left without a
 * mark, and each field that no value can be made for is put in [unfilled].
 */
internal class Filler(
    private val classes: () -> List<Class<*>>,
    private val plain: Set<String> = emptySet(),
    private val unfilled: MutableSet<String> = mutableSetOf(),
) {
    /** An instance with no constructor run, so that any class can be made with anything in it. */
    fun make(
        type: Class<*>,
        depth: Int = DEPTH,
    ): Any {
        val made = allocate(type)
        generateSequence(type) { it.superclass }
            .takeWhile { it.name.startsWith(APP) }
            .flatMap { it.declaredFields.asSequence() }
            .filterNot { Modifier.isStatic(it.modifiers) }
            .forEach { field -> set(made, field, depth) }
        return made
    }

    /** What an error of [type] says, made by each of its constructors: its message is written there. */
    fun thrown(type: Class<*>): String =
        type.declaredConstructors.filterNot { it.isSynthetic }.joinToString("\n") { constructor ->
            constructor.isAccessible = true
            val given =
                constructor.genericParameterTypes.mapIndexed { at, parameter ->
                    value(parameter, DEPTH, MARK_ALL) ?: missed("${type.name.removePrefix(APP)}.<init>$at")
                }
            constructor.newInstance(*given.toTypedArray()).toString()
        }

    private fun missed(name: String): Any? = null.also { unfilled += name }

    private fun set(
        made: Any,
        field: Field,
        depth: Int,
    ) {
        val name = "${field.declaringClass.name.removePrefix(APP)}.${field.name}"
        field.isAccessible = true
        val isPlain = name in plain
        if (field.type.isPrimitive) {
            if (!isPlain && TELLING.containsMatchIn(field.name)) number(field.type)?.let { field.set(made, it) }
            return
        }
        val isNumber = field.type == java.lang.Integer::class.java || field.type == java.lang.Long::class.java
        val value =
            if (isNumber) {
                number(field.type).takeIf { !isPlain && TELLING.containsMatchIn(field.name) } ?: one(field.type)
            } else {
                value(field.genericType, depth - 1, if (isPlain) PLAIN else MARK_ALL)
            }
        if (value != null) field.set(made, value) else missed(name)
    }

    private fun number(type: Class<*>): Any? =
        when (type) {
            Int::class.javaPrimitiveType, java.lang.Integer::class.java -> MARK_CODE.toInt()
            Long::class.javaPrimitiveType, java.lang.Long::class.java -> MARK_NUMBER.toLong()
            else -> null
        }

    private fun one(type: Class<*>): Any = if (type == java.lang.Long::class.java) 1L else 1

    @Suppress("CyclomaticComplexMethod", "ReturnCount") // One line for each kind of field.
    fun value(
        type: Type,
        depth: Int,
        text: String,
    ): Any? {
        fun inner(at: Int): Any? {
            val given = (type as? ParameterizedType)?.actualTypeArguments?.get(at) ?: Any::class.java
            return value(given, depth, text)
        }
        if (type is WildcardType) return value(type.upperBounds.first(), depth, text)
        if (type is TypeVariable<*>) return value(type.bounds.first(), depth, text)
        if (type is GenericArrayType) return arrayOfType(type.genericComponentType, depth, text)
        val raw = (if (type is ParameterizedType) type.rawType else type) as? Class<*> ?: return null
        return when {
            raw == Any::class.java -> text
            raw.isAssignableFrom(String::class.java) -> text
            raw == StringBuilder::class.java -> StringBuilder(text)
            raw == CharArray::class.java -> text.toCharArray()
            raw == ByteArray::class.java -> text.toByteArray()
            raw == File::class.java -> File(text)
            raw == Instant::class.java -> Instant.EPOCH
            raw == LongRange::class.java -> 1L..1L
            raw == YearMonth::class.java -> YearMonth.of(1, 1)
            raw == java.lang.Boolean::class.java || raw == Boolean::class.javaPrimitiveType -> true
            raw == java.lang.Integer::class.java || raw == Int::class.javaPrimitiveType -> 1
            raw == java.lang.Long::class.java || raw == Long::class.javaPrimitiveType -> 1L
            raw.isPrimitive -> null
            raw.isArray -> arrayOfType(raw.componentType!!, depth, text)
            raw.isEnum -> raw.enumConstants!!.first()
            raw == Lazy::class.java -> inner(0)?.let { lazyOf(it) }
            raw == Sequence::class.java -> inner(0)?.let { sequenceOf(it) }
            raw == Flow::class.java -> inner(0)?.let { flowOf(it) }
            raw == Pair::class.java -> inner(0) to inner(1)
            raw == Triple::class.java -> Triple(inner(0), inner(1), inner(2))
            Map::class.java.isAssignableFrom(raw) -> mapOf(inner(0) to inner(1))
            Set::class.java.isAssignableFrom(raw) -> setOfNotNull(inner(0))
            raw.isAssignableFrom(ArrayList::class.java) -> listOfNotNull(inner(0))
            raw.name.startsWith(APP) && depth > 0 -> concrete(raw)?.let { make(it, depth) }
            else -> null
        }
    }

    private fun arrayOfType(
        component: Type,
        depth: Int,
        text: String,
    ): Any? {
        val raw = (if (component is ParameterizedType) component.rawType else component) as? Class<*>
        return raw?.let { type ->
            value(component, depth, text)?.let { one ->
                java.lang.reflect.Array
                    .newInstance(type, 1)
                    .also {
                        java.lang.reflect.Array
                            .set(it, 0, one)
                    }
            }
        }
    }

    private fun concrete(type: Class<*>): Class<*>? =
        if (!type.isInterface && !Modifier.isAbstract(type.modifiers)) {
            type
        } else {
            classes().firstOrNull {
                type.isAssignableFrom(it) && !it.isInterface && !Modifier.isAbstract(it.modifiers) &&
                    !it.isAnonymousClass
            }
        }

    private fun allocate(type: Class<*>): Any {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val the = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return checkNotNull(unsafe.getMethod("allocateInstance", Class::class.java).invoke(the, type))
    }
}
