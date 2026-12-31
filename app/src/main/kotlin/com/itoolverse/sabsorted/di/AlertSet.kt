package com.itoolverse.sabsorted.di

import android.content.Context
import android.os.Build
import com.itoolverse.sabsorted.messaging.alert.AlertActionReceiver
import com.itoolverse.sabsorted.messaging.alert.AlertActivity
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertPrivacy
import com.itoolverse.sabsorted.messaging.alert.AlertSettling
import com.itoolverse.sabsorted.messaging.alert.AlertSources
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.AlertTexts
import com.itoolverse.sabsorted.messaging.alert.AndroidAlertBuilder
import com.itoolverse.sabsorted.messaging.alert.AndroidAlertWords
import com.itoolverse.sabsorted.messaging.alert.AndroidCodeClipboard
import com.itoolverse.sabsorted.messaging.alert.AndroidCopyNotices
import com.itoolverse.sabsorted.messaging.alert.AndroidPhoneLock
import com.itoolverse.sabsorted.messaging.alert.AndroidShownAlerts
import com.itoolverse.sabsorted.messaging.alert.AskedReplySims
import com.itoolverse.sabsorted.messaging.alert.AutoCopyingAlerts
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.CopyCode
import com.itoolverse.sabsorted.messaging.alert.ExplicitAlertIntents
import com.itoolverse.sabsorted.messaging.alert.KeyedChatGroups
import com.itoolverse.sabsorted.messaging.alert.LockWatch
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewestAlerts
import com.itoolverse.sabsorted.messaging.alert.SeenMarks
import com.itoolverse.sabsorted.messaging.alert.ShownAlerts
import com.itoolverse.sabsorted.messaging.alert.StoredSummaryFile
import com.itoolverse.sabsorted.messaging.alert.WakingClock
import com.itoolverse.sabsorted.messaging.alert.alertLimit
import com.itoolverse.sabsorted.messaging.alert.privacy
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.RecordedAlerts
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SimAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Optional
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * What an alert asks of the databases. Called only from other threads than the one that posts, and made when
 * first called, so that no alert waits for a database.
 */
class AlertQuestions(
    val simFor: suspend (chatKey: String) -> SimAnswer,
    val setCodeAlerted: suspend (AlertKey.Row) -> Unit,
    /** These two read memory alone. */
    val isSendSure: (AlertKey.Problem) -> Boolean,
    val unsentCount: () -> Int,
)

private fun oneThread(name: String): ExecutorService =
    Executors.newSingleThreadExecutor { work -> Thread(work, name).apply { isDaemon = true } }

/**
 * The poster and all that stands round it. They need each other, so each is made when it is first asked for.
 * From the outside in: [all] notes what every alert did, then the newest look of each alert is kept, then a code
 * is copied by itself, and last Android gets it.
 */
@Suppress("LongParameterList") // What the alerts read.
class AlertSet(
    private val context: Context,
    private val state: AlertStateFile,
    private val marks: SeenMarks,
    private val memory: AlertMemory,
    private val isReduced: () -> Boolean,
    private val sims: () -> List<Sim>?,
    private val questions: AlertQuestions,
    private val scope: CoroutineScope,
    private val wrapper: Optional<PartsWrapper>,
) {
    private val lock = AndroidPhoneLock(context)

    val lockWatch: LockWatch by lazy { LockWatch({ newest.isShowing(it) }, { newest.again(it) }, ::later) }

    private val replySims: AskedReplySims by lazy {
        AskedReplySims(
            simCount = { sims()?.size ?: 0 },
            ask = { chatKey, answer -> scope.launch(Dispatchers.IO) { answer(simFor(chatKey)) } },
            slotOf = { subId -> sims()?.firstOrNull { it.subId == subId }?.slot },
            isShowing = { newest.isShowing(it) },
            update = { newest.again(it) },
            later = ::later,
        )
    }

    private val poster: CheckedPoster by lazy {
        val sources =
            AlertSources(
                privacy = ::privacy,
                replySims = replySims,
                lock = lock,
                isSendSure = questions.isSendSure,
                isReduced = isReduced,
                built = { lockWatch.note(it) },
            )
        val builder =
            AndroidAlertBuilder(
                context = context,
                texts = AlertTexts(AndroidAlertWords(context), questions.unsentCount),
                intents = ExplicitAlertIntents(context, AlertActivity::class.java, AlertActionReceiver::class.java),
                sources = sources,
            )
        CheckedPoster(
            port = wrapper.around<ShownAlerts>(AndroidShownAlerts(context, builder)),
            marks = marks,
            file = StoredSummaryFile(File(context.filesDir, "alert_summary")),
            groups = KeyedChatGroups(File(context.filesDir, "chat_group_key")),
            clock = WakingClock(),
            executor = oneThread("alerts"),
            limit = alertLimit(Build.VERSION.SDK_INT),
        )
    }

    val copy = CopyCode(AndroidCodeClipboard(context), ::privacy, lock, AndroidCopyNotices(context))

    private val newest: NewestAlerts by lazy { NewestAlerts(AutoCopyingAlerts(poster, copy, oneThread("code-copy"))) }

    /** Everyone posts, updates and removes through this one. */
    val all: MessageAlerts by lazy {
        RecordedAlerts(newest, memory) { key ->
            scope.launch(Dispatchers.IO) { quietly(Unit) { questions.setCodeAlerted(key) } }
        }
    }

    val settling: AlertSettling by lazy {
        AlertSettling(
            dismissed = { tag, heard -> poster.dismissed(tag, heard) },
            forget = { lockWatch.forget(it) },
            drop = { replySims.drop(it) },
            forgetNewest = { newest.forget(it) },
        )
    }

    private fun privacy(): AlertPrivacy = state.read().privacy()

    // Without an answer the button opens the chat, where the SIM is asked for.
    private suspend fun simFor(chatKey: String) = quietly<SimAnswer>(SimAnswer.Ask) { questions.simFor(chatKey) }

    private fun later(
        delayMs: Long,
        work: () -> Unit,
    ) {
        scope.launch(Dispatchers.IO) {
            delay(delayMs)
            work()
        }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private suspend fun <T> quietly(
        otherwise: T,
        work: suspend () -> T,
    ): T =
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            otherwise
        }
}
