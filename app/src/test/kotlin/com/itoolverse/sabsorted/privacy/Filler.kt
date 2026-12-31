// Values with marks in them for any type, so that whatever takes or holds text is given some.

package com.itoolverse.sabsorted.privacy

import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.GenericArrayType
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType

private const val APP = "com.itoolverse.sabsorted."
private const val PLAIN = "plain"

/**
 * [classes] are those of the app, for an interface to be given one of. A field named in [plain] is left without a
 * mark.
 */
internal class Filler(
    private val classes: () -> List<Class<*>>,
    private val plain: Map<String, String> = emptyMap(),
) {
    /** An instance with no constructor run, so that any class can be made with anything in it. */
    fun make(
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
        val value = value(field.genericType, depth - 1, if (name in plain) PLAIN else MARK_ALL)
        if (value != null) field.set(made, value)
    }

    @Suppress("ReturnCount") // One for each kind of type that has no value here.
    @Suppress("CyclomaticComplexMethod") // One line for each kind of field.
    fun value(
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

    @Suppress("ReturnCount") // One for each kind of type that has no value here.
    private fun arrayOfType(
        component: Type,
        depth: Int,
        text: String,
    ): Any? {
        val raw = (if (component is ParameterizedType) component.rawType else component) as? Class<*> ?: return null
        val one = value(component, depth, text) ?: return null
        return java.lang.reflect.Array
            .newInstance(raw, 1)
            .also {
                java.lang.reflect.Array
                    .set(it, 0, one)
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
