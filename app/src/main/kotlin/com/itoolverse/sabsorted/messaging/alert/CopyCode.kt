// Copying a code, from the button of an alert or by itself (OTP-1, OTP-6, OTP-8, LOCK-4).

package com.itoolverse.sabsorted.messaging.alert

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import com.itoolverse.sabsorted.R
import java.util.concurrent.Executor

/** `ClipDescription.EXTRA_IS_SENSITIVE`, which Android 13 added: it then shows no preview of what was copied. */
private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"

private const val REMEMBERED = 50

fun interface CodeClipboard {
    fun put(code: String)
}

class AndroidCodeClipboard(
    private val context: Context,
) : CodeClipboard {
    override fun put(code: String) {
        val clip = ClipData.newPlainText("", code)
        clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }
}

/** Short words to the person. None of them holds the code. */
interface CopyNotices {
    fun copied()

    fun unlockFirst()

    fun inApp()
}

class AndroidCopyNotices(
    private val context: Context,
) : CopyNotices {
    override fun copied() = tell(R.string.alert_code_copied)

    override fun unlockFirst() = tell(R.string.alert_copy_unlock)

    override fun inApp() = tell(R.string.alert_copy_in_app)

    private fun tell(text: Int) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }
}

enum class CopyEnd { COPIED, LOCKED, IN_APP, NOTHING }

class CopyCode(
    private val clipboard: CodeClipboard,
    private val privacy: () -> AlertPrivacy,
    private val lock: PhoneLock,
    private val notices: CopyNotices,
    private val sdk: Int = Build.VERSION.SDK_INT,
) {
    private val done = LinkedHashSet<AlertKey>()

    /** The tap on a button. [unlockFirst] is what the button was built with. */
    fun button(
        code: String?,
        unlockFirst: Boolean,
    ): CopyEnd {
        if (code == null) return CopyEnd.NOTHING
        val chosen = privacyNow()
        val end =
            when {
                chosen.appLock -> CopyEnd.IN_APP
                isLocked() && (unlockFirst || !chosen.copyCodesWhileLocked) -> CopyEnd.LOCKED
                else -> put(code)
            }
        runCatching {
            when (end) {
                CopyEnd.IN_APP -> notices.inApp()

                CopyEnd.LOCKED -> notices.unlockFirst()

                // From Android 13 on the phone says so itself.
                CopyEnd.COPIED -> if (sdk < Build.VERSION_CODES.TIRAMISU) notices.copied()

                CopyEnd.NOTHING -> Unit
            }
        }
        return end
    }

    /**
     * "Copy codes automatically": the first code of a message just received, once, and without a word. A code
     * that only sorting found comes with an update of the alert ([isUpdate]), and is copied then.
     */
    fun automatically(
        alert: NewAlert,
        isUpdate: Boolean = false,
    ) {
        val isWithText = alert.content == AlertContent.TEXT || alert.content == AlertContent.LAST_COPY
        val code =
            alert.codes
                ?.codes
                ?.firstOrNull()
                ?.value
        if (!isWithText || code == null) return
        // Each message has one chance, at the first of its alerts that has a code: posted again, or updated, it
        // must not take the place of what the person has copied since.
        val isFirst = isFirst(alert.key)
        val isNew = alert.way != AlertWay.HOLD_BACK && (isUpdate || alert.receivedElapsedMs != null)
        val chosen = privacyNow()
        val isAllowed =
            chosen.copyCodesAutomatically && !chosen.appLock && (chosen.copyCodesWhileLocked || !isLocked())
        if (isFirst && isNew && isAllowed) put(code)
    }

    /** [new] takes the alert of [old] for the same message: what was copied of that one is copied of this one. */
    fun takeOver(
        old: AlertKey,
        new: AlertKey,
    ) {
        if (synchronized(done) { old in done }) isFirst(new)
    }

    private fun isFirst(of: AlertKey) =
        synchronized(done) {
            done.add(of).also { if (done.size > REMEMBERED) done.remove(done.first()) }
        }

    private fun put(code: String) =
        if (runCatching { clipboard.put(code) }.isSuccess) CopyEnd.COPIED else CopyEnd.NOTHING

    // Unread, it may be that app lock is on, and that the phone is locked.
    private fun privacyNow() = runCatching { privacy() }.getOrDefault(AlertPrivacy(appLock = true))

    private fun isLocked() = runCatching { lock.isLocked() }.getOrDefault(true)
}

/**
 * [alerts], and a code just received is copied once its alert has been handed over: the copy is never before the
 * alert, and never in its way.
 */
class AutoCopyingAlerts(
    private val alerts: MessageAlerts,
    private val copy: CopyCode,
    private val background: Executor,
) : MessageAlerts by alerts {
    /** The alerts this process posted, the newest last. */
    private val posted = LinkedHashSet<AlertKey>()

    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        alerts.post(alert, done)
        copyLater(alert)
    }

    override fun replace(
        old: AlertKey,
        new: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        alerts.replace(old, new, done)
        // In the same turn, after whatever copying the old one still waits for.
        later { copy.takeOver(old, new.key) }
        copyLater(new)
    }

    override fun update(alert: NewAlert) {
        alerts.update(alert)
        // Only an alert that is showing changes. One that an ended process posted may have had its code copied,
        // and the person has copied other things since.
        val isOurs = synchronized(posted) { alert.key in posted }
        later { if (isOurs && alerts.isShowing(alert.key)) copy.automatically(alert, isUpdate = true) }
    }

    private fun copyLater(alert: NewAlert) {
        synchronized(posted) {
            posted += alert.key
            if (posted.size > REMEMBERED) posted.remove(posted.first())
        }
        later { copy.automatically(alert) }
    }

    private fun later(work: () -> Unit) {
        runCatching { background.execute(work) }
    }
}
