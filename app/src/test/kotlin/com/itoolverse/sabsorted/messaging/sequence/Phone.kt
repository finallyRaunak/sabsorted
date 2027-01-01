// The phone of one run: all that outlives the app's process, and the places where that process can end.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.fake.FakeAlertClock
import com.itoolverse.sabsorted.messaging.fake.FakeFetchedTables
import com.itoolverse.sabsorted.messaging.fake.FakeMmsPort
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables
import com.itoolverse.sabsorted.messaging.fake.FakeShownAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeSmsPort
import com.itoolverse.sabsorted.messaging.fake.FakeUniqueWork
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.mms.PictureSendPort
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.ResultAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

internal const val START_AT = 1_800_000_000_000L
internal const val PACKAGE = "com.itoolverse.sabsorted"
internal const val OWN = "+910000000009"

/** One database as it can be: there, gone, or held so that a caller waits. */
internal class Gate {
    var isUnreadable = false
    var held: CompletableDeferred<Unit>? = null

    fun hold() {
        if (held == null) held = CompletableDeferred()
    }

    fun release() {
        held?.complete(Unit)
        held = null
    }
}

internal class GivenPicture(
    val bytes: ByteArray,
    val address: ResultAddress,
)

internal class Phone(
    val folder: File,
) {
    var now = START_AT

    /** As [now], but never set. */
    var trueMs = START_AT
        private set
    var boot = 1

    /** Numbers the alerts about a lost answer. */
    var problems = 0L

    /** The chats the person was told a typed answer is lost for. */
    val toldLost = mutableListOf<String?>()

    /** What would have ended the app by its own error, in any process. */
    val errors = mutableListOf<Throwable>()

    /** Run once, at the next asking for the SIMs. */
    var atSims: (() -> Unit)? = null

    /** Places passed where a process can end; it ends at [dieAt]. */
    var points = 0
        private set
    var dieAt = Int.MAX_VALUE
    val isDead get() = points >= dieAt

    private var isUnmarked = false

    fun point() {
        if (!isUnmarked && ++points >= dieAt) throw Killed()
    }

    /** What the test itself reads is no place where the app can end. */
    fun <T> unmarked(read: () -> T): T {
        isUnmarked = true
        return try {
            read()
        } finally {
            isUnmarked = false
        }
    }

    /** Null where the run has no backup, restore or removal. */
    var long: LongPhone? = null

    /** Told at each place of the long work, by name: something happens in the middle of it. */
    var inside: ((String) -> Unit)? = null
    var onAdded: (MessageKind, Long) -> Unit = { _, _ -> }
    var onRemoved: (StoredMessage) -> Unit = {}
    var onOldCodes: () -> Unit = {}

    fun gate(name: String) {
        point()
        inside?.invoke(name)
    }

    var generations = 0

    val tables =
        FakeReceiveTables().also {
            it.change("ALTER TABLE sms ADD COLUMN thread_id INTEGER")
            it.change("ALTER TABLE pdu ADD COLUMN m_id TEXT")
        }
    val fetched = FakeFetchedTables(tables)
    val facts = FakePhone().apply { countries = mapOf(1 to "IN", 2 to "IN") }
    val made = MadePhone()
    var role = true
        set(value) {
            field = value
            made.ready = value
            facts.ready = value
        }
    val access =
        object : SmsAccess {
            override fun isReady() = role
        }

    val radio = FakeSmsPort()
    val mms = FakeMmsPort()
    val pictureSends = mutableListOf<GivenPicture>()
    val pictureSendPort =
        PictureSendPort { file, _, address ->
            point()
            pictureSends += GivenPicture(File(folder, "send/$file").readBytes(), address)
            point()
        }
    val work = FakeUniqueWork()

    /** The files of the app's parts. A process that ends loses nothing written, so nothing is flushed: it is slow. */
    val files =
        object : SafeFiles() {
            override fun sync(path: File) = Unit

            override fun write(
                file: File,
                text: String,
            ) = file.writeText(text)
        }

    /** Time since boot, as alerts and receiving see it. */
    val clock = FakeAlertClock()
    val android = FakeShownAlerts(clock)

    val phoneState = FakePhoneState()
    private val chosen = MutableStateFlow(AppSettings())
    val settings =
        object : SettingsRepository {
            override val settings = chosen

            override suspend fun update(change: (AppSettings) -> AppSettings): Boolean {
                point()
                chosen.value = change(chosen.value)
                return true
            }
        }

    val user = Gate()
    val derived = Gate()

    fun passes(ms: Long) {
        now += ms
        trueMs += ms
        clock.advance(ms)
        radio.elapsed += ms
        mms.elapsed += ms
        made.nowSeconds = now / 1_000
        facts.now = now
    }
}

/** [real] with a place before and after each of its calls where the process can end. */
internal inline fun <reified T : Any> Phone.pointed(real: T): T = pointed(T::class.java, real)

internal fun <T : Any> Phone.pointed(
    type: Class<T>,
    real: T,
): T {
    val proxy =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments ->
            val own = method.declaringClass == Any::class.java
            if (!own) point()
            if (!own && method.name == "sims") atSims?.also { atSims = null }?.invoke()
            val answer =
                try {
                    method.invoke(real, *(arguments ?: emptyArray()))
                } catch (thrown: InvocationTargetException) {
                    throw thrown.targetException
                }
            if (!own) point()
            answer
        }
    return type.cast(proxy)
}
