@file:OptIn(ExperimentalCoroutinesApi::class)

package com.itoolverse.sabsorted.ui.components

import com.itoolverse.sabsorted.ui.components.GoTopRule.Shows.ACTIONS
import com.itoolverse.sabsorted.ui.components.GoTopRule.Shows.GO_TOP
import com.itoolverse.sabsorted.ui.components.GoTopRule.Shows.RETURNING
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

private val REST_AT_TOP = ListMovement(moving = false, atTop = true)
private val MOVING_AT_TOP = ListMovement(moving = true, atTop = true)
private val MOVING = ListMovement(moving = true, atTop = false)
private val REST = ListMovement(moving = false, atTop = false)

class GoTopRuleTest {
    private val rule = GoTopRule()
    private val list = MutableStateFlow(REST_AT_TOP)

    private fun test(steps: TestScope.() -> Unit) =
        runTest {
            backgroundScope.launch { rule.follow(list) }
            runCurrent()
            steps()
        }

    private fun TestScope.now(movement: ListMovement) {
        list.value = movement
        runCurrent()
    }

    private fun TestScope.wait(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    private fun assertShows(expected: GoTopRule.Shows) = assertEquals(expected, rule.shows.value)

    @Test
    fun `search and write show at the start`() = test { assertShows(ACTIONS) }

    @Test
    fun `scrolling away shows only go to top`() =
        test {
            now(MOVING)
            assertShows(GO_TOP)
        }

    @Test
    fun `it stays 1800 ms after the list stops`() =
        test {
            now(MOVING)
            wait(10_000)
            assertShows(GO_TOP)
            now(REST)
            wait(1799)
            assertShows(GO_TOP)
            wait(1)
            assertShows(RETURNING)
        }

    @Test
    fun `search and write take taps again a moment after they return`() =
        test {
            now(MOVING)
            now(REST)
            wait(1800)
            wait(399)
            assertShows(RETURNING)
            wait(1)
            assertShows(ACTIONS)
        }

    @Test
    fun `scrolling again inside the wait starts the wait over`() =
        test {
            now(MOVING)
            now(REST)
            wait(1000)
            now(MOVING)
            wait(5000)
            now(REST)
            wait(1799)
            assertShows(GO_TOP)
            wait(1)
            assertShows(RETURNING)
        }

    @Test
    fun `a tap on go to top takes the list up and go to top leaves at the top`() =
        test {
            now(MOVING)
            now(REST)
            wait(500)
            now(MOVING)
            assertShows(GO_TOP)
            now(MOVING_AT_TOP)
            assertShows(RETURNING)
            now(REST_AT_TOP)
            wait(400)
            assertShows(ACTIONS)
            wait(5000)
            assertShows(ACTIONS)
        }

    @Test
    fun `a jump to the top with no movement also hides it`() =
        test {
            now(MOVING)
            now(REST)
            now(REST_AT_TOP)
            assertShows(RETURNING)
            wait(400)
            assertShows(ACTIONS)
        }

    @Test
    fun `a list too short to scroll keeps search and write`() =
        test {
            now(MOVING_AT_TOP)
            assertShows(ACTIONS)
            now(REST_AT_TOP)
            wait(5000)
            assertShows(ACTIONS)
        }

    @Test
    fun `pulling at the top never shows go to top`() =
        test {
            now(MOVING_AT_TOP)
            assertShows(ACTIONS)
            wait(3000)
            assertShows(ACTIONS)
        }

    @Test
    fun `scrolling while they return shows go to top again`() =
        test {
            now(MOVING)
            now(REST)
            wait(1900)
            now(MOVING)
            assertShows(GO_TOP)
        }
}
