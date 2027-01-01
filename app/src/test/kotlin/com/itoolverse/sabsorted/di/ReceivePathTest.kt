package com.itoolverse.sabsorted.di

import android.content.Context
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.messaging.send.FailedSends
import com.itoolverse.sabsorted.messaging.send.Sender
import dagger.Lazy
import dagger.Provides
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Method
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.util.Optional

/**
 * What Hilt makes when a receiver asks for its parts. Nothing of it may be, or need, a database, settings, the
 * data layer or WorkManager: an alert waits for none of them.
 */
class ReceivePathTest {
    private val modules =
        listOf(
            ReceiveModule,
            AlertModule,
            SendModule,
            PictureModule,
            StartModule,
            DataModule,
            SyncModule,
        )

    private val makers: Map<Type, Method> =
        modules
            .flatMap { it.javaClass.declaredMethods.toList() }
            .filter { it.isAnnotationPresent(Provides::class.java) }
            .associateBy { it.genericReturnType }

    private class Made(
        val at: Set<Type>,
        /** Made only when first asked for. */
        val later: Set<Type>,
        val by: Set<Class<*>>,
    )

    private fun madeFor(asked: List<Type>): Made {
        val at = LinkedHashSet<Type>()
        val later = LinkedHashSet<Type>()
        val by = LinkedHashSet<Class<*>>()
        val open = ArrayDeque(asked)
        while (open.isNotEmpty()) {
            val type = open.removeFirst()
            // Empty in every build that is given to anyone.
            if (type is ParameterizedType && type.rawType == Optional::class.java) continue
            if (type is ParameterizedType && type.rawType == Lazy::class.java) {
                later += type.actualTypeArguments.single()
            } else if (at.add(type) && type != Context::class.java) {
                val maker = checkNotNull(makers[type]) { "nothing makes $type" }
                by += maker.declaringClass
                open += maker.genericParameterTypes
            }
        }
        return Made(at, later, by)
    }

    private val made = madeFor(AppReceiveEntryPoint::class.java.methods.map { it.genericReturnType })

    @Test
    fun `nothing that opens a file of the data layer is made`() {
        val forbidden =
            listOf(
                DatabaseAccess::class.java,
                SettingsRepository::class.java,
                PhoneStateRepository::class.java,
                MessageStore::class.java,
            )

        assertEquals(emptyList<Type>(), forbidden.filter { it in made.at })
    }

    @Test
    fun `the parts come from the two modules for it, and the phone's facts and the scope alone from another`() {
        val others = made.at.filter { makers[it]?.declaringClass == DataModule::class.java }

        assertEquals(setOf<Type>(AndroidPhoneFacts::class.java, CoroutineScope::class.java), others.toSet())
        assertEquals(
            setOf<Class<*>>(ReceiveModule::class.java, AlertModule::class.java, DataModule::class.java),
            made.by,
        )
    }

    @Test
    fun `what needs a database is named, and made only when another thread asks for it`() {
        assertEquals(
            setOf<Type>(Sender::class.java, DatabaseAccess::class.java, FailedSends::class.java),
            made.later,
        )
    }

    @Test
    fun `the check sees a database where there is one`() {
        assertTrue(DatabaseAccess::class.java in madeFor(listOf(Sender::class.java)).at)
    }
}
