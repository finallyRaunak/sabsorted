package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.data.user.OperationState

/** Ends a run that cannot go on now. */
internal class Halt(
    val problem: RestoreProblem,
) : Exception() {
    val state: OperationState
        get() =
            if (problem == RestoreProblem.FILE_BROKEN || problem == RestoreProblem.ENDED) {
                OperationState.FAILED
            } else {
                OperationState.PAUSED
            }
}
