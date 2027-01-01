package com.itoolverse.sabsorted.messaging.alert

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.graphics.Color
import android.view.ViewGroup.LayoutParams
import android.widget.FrameLayout
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.posting
import com.itoolverse.sabsorted.parser.AlertChannel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val CODE_TEXT = "Your Made Shop code is 482913. It is valid for 10 minutes."
private const val TWO_CODES_TEXT = "Use 482913 to sign in, and 771100 to confirm the payment."
private const val BANK_TEXT = "Rs 500 debited from A/c XX00 at Made Store. Not you? Call your bank."

// The clock of these tests starts near zero, so the header reads "now" for this on any day.
private const val NOW = 1L

/** The alerts as Android's own notification layouts draw them, expanded. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Suppress("DEPRECATION") // Making the views of a built notification is what Android itself shows.
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class AlertScreenshotTest {
    @Test
    fun light() = capture("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = capture("dark")

    @Test
    @Config(qualifiers = "+hi")
    fun hindiLight() = capture("hindi-light")

    @Test
    @Config(qualifiers = "+hi-night", fontScale = 2f)
    fun hindiLargeTextDark() = capture("hindi-large-text-dark")

    private fun capture(suffix: String) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        // Android's layouts for notifications take their colours from this theme, light or dark.
        activity.setTheme(android.R.style.Theme_DeviceDefault_DayNight)

        fun picture(
            state: String,
            notification: Notification,
        ) {
            val recovered = Notification.Builder.recoverBuilder(activity, notification)
            val views = recovered.createBigContentView() ?: recovered.createContentView()
            val frame = FrameLayout(activity)
            val view = views.apply(activity, frame)
            frame.addView(view)
            val night = suffix.endsWith("dark")
            frame.setBackgroundColor(Color.parseColor(if (night) "#1E2025" else "#FFFFFF"))
            activity.setContentView(frame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            frame.captureRoboImage("alert-$state-$suffix.png", options)
        }

        states(activity).forEach { (state, notification) -> picture(state, notification) }
    }

    private fun states(activity: Activity): List<Pair<String, Notification>> {
        fun build(
            alert: NewAlert,
            privacy: AlertPrivacy = AlertPrivacy(),
            sim: ReplySim = ReplySim.Direct(),
            isLocked: Boolean = false,
        ) = builder(activity, privacy, sim, isLocked = isLocked).build(alert.posting(group = null))

        val code =
            made(sender = "AX-MADESH-S", body = CODE_TEXT, codes = codes("482913"), listDateMs = NOW)
        val twoCodes = made(body = TWO_CODES_TEXT, codes = codes("482913", "771100"), listDateMs = NOW)
        val bank = made(sender = "AX-MADEBK-S", body = BANK_TEXT, channel = AlertChannel.MONEY, listDateMs = NOW)
        val picture = made(body = null, content = AlertContent.PICTURE_WAITING, listDateMs = NOW)
        val lastCopy =
            made(AlertKey.LastCopy("x", 1), body = BANK_TEXT, content = AlertContent.LAST_COPY, listDateMs = NOW)
        val notSent = Posting.Problem(AlertKey.Problem(ProblemKind.UNSENT, 1), "chat", 0, 9)
        return listOf(
            "code-one" to build(code),
            "code-two" to build(twoCodes, sim = ReplySim.Direct(1, 2)),
            "code-hidden" to build(twoCodes, AlertPrivacy(appLock = true)),
            "lock-screen" to build(code).publicVersion,
            "locked" to build(twoCodes, isLocked = true),
            "empty" to build(made(body = "", listDateMs = NOW)),
            "bank" to build(bank),
            "picture" to build(picture, sim = ReplySim.Direct(1, 2)),
            "last-copy" to build(lastCopy),
            "not-sent" to builder(activity, sendSure = true).build(notSent),
            "backup-failed" to builder(activity).build(problem(ProblemKind.BACKUP_FAILED)),
            "backup-paused" to builder(activity).build(problem(ProblemKind.BACKUP_PAUSED)),
            "backup-old" to builder(activity).build(problem(ProblemKind.BACKUP_OLD)),
            "backup-smaller" to builder(activity).build(problem(ProblemKind.BACKUP_SMALLER)),
            "summary" to builder(activity).build(Posting.Summary(4, NOW, sound = false, stamp = 9)),
        )
    }

    private fun problem(kind: ProblemKind) = Posting.Problem(AlertKey.Problem(kind), null, NOW, 9)

    private fun builder(
        activity: Activity,
        privacy: AlertPrivacy = AlertPrivacy(),
        sim: ReplySim = ReplySim.Direct(),
        sendSure: Boolean = false,
        isLocked: Boolean = false,
    ): AndroidAlertBuilder {
        val sims =
            object : ReplySims {
                override fun of(alert: NewAlert) = sim

                override fun drop(tag: String) = Unit
            }
        return AndroidAlertBuilder(
            context = activity,
            texts = AlertTexts(AndroidAlertWords(activity)),
            intents = ExplicitAlertIntents(activity, Activity::class.java, Activity::class.java),
            sources = AlertSources({ privacy }, sims, { isLocked }, isSendSure = { sendSure }),
            icon = { R.drawable.ic_alert },
        )
    }

    private val options =
        RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = CHANGE_THRESHOLD))

    private companion object {
        const val CHANGE_THRESHOLD = 0.0001f
    }
}
