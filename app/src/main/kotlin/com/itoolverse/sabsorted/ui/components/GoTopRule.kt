package com.itoolverse.sabsorted.ui.components

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

private const val STAYS_MILLIS = 1800L
private const val RETURNING_MILLIS = 400L

internal data class ListMovement(
    val moving: Boolean,
    val atTop: Boolean,
)

/** Which floating buttons a list gets, from how it moves. */
internal class GoTopRule {
    /** While RETURNING, search and write show but ignore taps: a late tap meant for go to top opens nothing. */
    enum class Shows { ACTIONS, GO_TOP, RETURNING }

    private val state = MutableStateFlow(Shows.ACTIONS)
    val shows: StateFlow<Shows> = state

    suspend fun follow(movements: Flow<ListMovement>) =
        movements.collectLatest {
            when {
                it.atTop -> {
                    giveWay()
                }

                it.moving -> {
                    state.value = Shows.GO_TOP
                }

                else -> {
                    if (state.value == Shows.GO_TOP) delay(STAYS_MILLIS)
                    giveWay()
                }
            }
        }

    // Go to top makes way for search and write.
    private suspend fun giveWay() {
        if (state.value == Shows.ACTIONS) return
        state.value = Shows.RETURNING
        delay(RETURNING_MILLIS)
        state.value = Shows.ACTIONS
    }
}
