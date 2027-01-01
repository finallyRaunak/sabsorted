// Each step of a start, done by the part of the app that owns it.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.mms.Pictures
import com.itoolverse.sabsorted.messaging.send.Sending

/** The steps that are one call. [reserve] makes or checks the reserve, and only with the SMS role. */
class StartCalls(
    val heldRetries: () -> Unit,
    val reserve: () -> Unit,
    /** The data layer's start. */
    val data: suspend () -> Unit,
    val snapshot: suspend () -> Unit,
    /** The data layer's work at an opening of the app. */
    val appOpened: suspend () -> Unit = {},
    /** Removals, restore and backups. It only sets them going, as the steps after it are waited for. */
    val longWork: (StartStepName) -> Unit = {},
)

/** Each part is asked for only when its step comes, so that none is made before an alert is posted. */
@Suppress("LongParameterList") // One for each part that has a step.
class AppStartWork(
    private val calls: StartCalls,
    private val clock: () -> ClockWatch,
    private val floor: () -> FloorKeeper,
    private val missed: () -> MissedAlerts,
    private val sending: () -> Sending,
    private val pictures: () -> Pictures,
    private val afterSorting: () -> AfterSorting,
    private val storage: () -> StorageWatch,
) {
    /** Of the last check for missed alerts. */
    var isMissedWhole = true
        private set

    suspend fun run(step: StartStepName) {
        when (step) {
            StartStepName.HELD -> calls.heldRetries()
            StartStepName.RESERVE -> calls.reserve()
            StartStepName.CLOCK -> clock().note()
            StartStepName.FLOOR -> floor().keep()
            StartStepName.MISSED -> isMissedWhole = missed().run()
            StartStepName.SENDS -> sending().recover()
            StartStepName.DOWNLOADS -> pictures().recover()
            StartStepName.DATA -> calls.data()
            StartStepName.REMOVALS, StartStepName.RESTORE, StartStepName.BACKUPS -> calls.longWork(step)
            StartStepName.SNAPSHOT -> calls.snapshot()
            StartStepName.APP_OPENED -> calls.appOpened()
            StartStepName.AFTER_SORTING -> afterSorting().run(null)
            StartStepName.STORAGE -> storage().check()
        }
    }
}
