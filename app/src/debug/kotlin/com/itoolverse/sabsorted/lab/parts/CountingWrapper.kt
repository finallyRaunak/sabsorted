// Stands round the parts through which the app reaches Android, in debug builds. It counts their calls by name,
// never by an argument or an answer, and does what a plan says at one of them.

package com.itoolverse.sabsorted.lab.parts

import com.itoolverse.sabsorted.di.PartsWrapper
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val PLAN = "plan"
private const val RECORD = "record"
private const val CALLS = "calls"
private const val DONE = "done"

/** What a `fail` rule throws. */
internal class LabFault : RuntimeException("lab")

/**
 * [folder] holds `plan`, read once when this is made and removed before it is used, so that the next process
 * lives; `record`, which when there makes every call a line of `calls`; and `done`, a line for each rule that
 * was met, on disk before it is acted on.
 *
 * A checked exception that a part throws without saying so arrives wrapped, as a [Proxy] cannot throw it, except
 * where [asThrown] undoes that.
 */
internal class CountingWrapper(
    private val folder: File,
    private val kill: () -> Unit,
    private val sleep: (Long) -> Unit = Thread::sleep,
) : PartsWrapper {
    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    private val rules: List<Rule> = takePlan()
    private val isRecording = File(folder, RECORD).exists()

    fun counts(): Map<String, Int> = counts.mapValues { it.value.get() }

    override fun <T : Any> wrapped(
        type: Class<T>,
        part: T,
    ): T =
        if (type.isInterface) {
            asThrown(type, Proxy.newProxyInstance(type.classLoader, arrayOf(type), Handler(type.simpleName, part)))
        } else {
            // A shrunk build makes one class of an interface and its only implementation: then nothing is counted.
            part
        }

    // A plan that cannot be removed is not used: it would end every process after this one too.
    private fun takePlan(): List<Rule> {
        val file = File(folder, PLAN)
        val text =
            runCatching { file.takeIf { it.isFile }?.readText() }
                .getOrNull()
                ?.takeIf { file.delete() }
        return text?.let { parsePlan(it) ?: emptyList<Rule>().also { append(DONE, "bad plan", isForced = true) } }
            ?: emptyList()
    }

    private fun append(
        name: String,
        line: String,
        isForced: Boolean = false,
    ) {
        synchronized(counts) {
            // Nothing of the app is to fail because this could not be written.
            runCatching {
                folder.mkdirs()
                FileOutputStream(File(folder, name), true).use {
                    it.write("$line\n".toByteArray())
                    if (isForced) it.fd.sync()
                }
            }
        }
    }

    private inner class Handler(
        private val partName: String,
        private val part: Any,
    ) : InvocationHandler {
        override fun invoke(
            proxy: Any,
            method: Method,
            args: Array<out Any?>?,
        ): Any? {
            if (method.declaringClass == Any::class.java) return own(proxy, method, args)
            val call = "$partName.${method.name}"
            val nth = counts.getOrPut(call) { AtomicInteger() }.incrementAndGet()
            if (isRecording) append(CALLS, call)
            val met = rules.filter { it.call == call && it.nth == nth }
            met.forEach { note(it) }
            met.filter { it.act == Act.WAIT }.forEach { sleep(it.waitMs) }
            return when {
                met.any { it.act == Act.BEFORE } -> {
                    kill()
                    // Reached only where [kill] ends nothing, as in a test.
                    forward(method, args)
                }

                met.any { it.act == Act.FAIL } -> {
                    throw LabFault()
                }

                met.any { it.act == Act.FALSE } -> {
                    nothingOf(method.returnType)
                }

                met.any { it.act == Act.AFTER } -> {
                    try {
                        forward(method, args)
                    } finally {
                        kill()
                    }
                }

                else -> {
                    forward(method, args)
                }
            }
        }

        private fun note(rule: Rule) = append(DONE, "${rule.act.name.lowercase()} ${rule.call} ${rule.nth}", true)

        // What InvocationTargetException wraps is thrown on as it was. A Proxy gives the arguments as an array.
        @Suppress("SwallowedException", "SpreadOperator")
        private fun forward(
            method: Method,
            args: Array<out Any?>?,
        ): Any? {
            method.isAccessible = true
            return try {
                method.invoke(part, *args.orEmpty())
            } catch (wrapped: InvocationTargetException) {
                throw wrapped.targetException
            }
        }

        private fun own(
            proxy: Any,
            method: Method,
            args: Array<out Any?>?,
        ): Any? =
            when (method.name) {
                "equals" -> isSame(proxy, args?.firstOrNull())
                "hashCode" -> part.hashCode()
                else -> part.toString()
            }

        private fun isSame(
            proxy: Any,
            other: Any?,
        ): Boolean {
            if (other === proxy) return true
            val handler = other?.takeIf { Proxy.isProxyClass(it.javaClass) }?.let(Proxy::getInvocationHandler)
            return part == ((handler as? Handler)?.part ?: other)
        }
    }

    // What "no" looks like for a type: false, 0, or null.
    private fun nothingOf(type: Class<*>): Any? =
        when (type) {
            Boolean::class.javaPrimitiveType -> false
            Long::class.javaPrimitiveType -> 0L
            Int::class.javaPrimitiveType -> 0
            else -> null
        }
}
