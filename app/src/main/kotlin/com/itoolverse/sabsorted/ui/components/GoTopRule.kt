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
    val dragged: Boolean = false,
)

/** Which floating buttons a list gets, from how it moves. */
internal class GoTopRule {
    /**
     * While RETURNING, search and write show but ignore taps: a late tap meant for go to top opens nothing.
     * Only where go to top could be tapped a moment before: after a tap on it, and when its wait ends.
     */
    enum class Shows { ACTIONS, GO_TOP, RETURNING }

    private val state = MutableStateFlow(Shows.ACTIONS)
    val shows: StateFlow<Shows> = state

    private var tapped = false

    /** Go to top was tapped, and is about to take the list up. */
    fun tapped() {
        tapped = true
    }

    suspend fun follow(movements: Flow<ListMovement>) =
        movements.collectLatest {
            // A finger on the list takes over from go to top.
            if (it.dragged) tapped = false
            when {
                it.atTop -> {
                    // Reached by hand, nobody is aiming at go to top.
                    if (state.value == Shows.GO_TOP && !tapped) state.value = Shows.ACTIONS else giveWay()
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
        tapped = false
    }
}
