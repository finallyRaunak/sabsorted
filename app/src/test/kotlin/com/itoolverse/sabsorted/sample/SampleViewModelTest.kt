// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.sample

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.itoolverse.sabsorted.MainDispatcherRule
import com.itoolverse.sabsorted.parser.fixtures.MadeUpSms
import com.itoolverse.sabsorted.parser.fixtures.madeUpSms
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The pattern for a ViewModel test: plain JVM, a fake repository written by hand, state read with Turbine.
 * The sample types below exist only to show it.
 */
class SampleViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeMessageRepository()

    @Test
    fun `state follows the repository`() =
        runTest {
            SampleViewModel(repository).state.test {
                assertEquals(SampleUiState(messageCount = 0), awaitItem())

                repository.receive(madeUpSms())

                assertEquals(SampleUiState(messageCount = 1), awaitItem())
            }
        }

    @Test
    fun `deleting a sender removes only that sender's messages`() =
        runTest {
            repository.receive(madeUpSms { sender = phoneSender(1) })
            repository.receive(madeUpSms { sender = phoneSender(2) })
            val viewModel = SampleViewModel(repository)

            viewModel.state.test {
                assertEquals(SampleUiState(messageCount = 2), awaitItem())

                viewModel.onDeleteSender(phoneSender(1))

                assertEquals(SampleUiState(messageCount = 1), awaitItem())
            }
        }
}

private interface MessageRepository {
    fun messages(): Flow<List<MadeUpSms>>

    suspend fun deleteFrom(sender: String)
}

private class FakeMessageRepository : MessageRepository {
    private val stored = MutableStateFlow(emptyList<MadeUpSms>())

    fun receive(sms: MadeUpSms) = stored.update { it + sms }

    override fun messages(): Flow<List<MadeUpSms>> = stored

    override suspend fun deleteFrom(sender: String) = stored.update { all -> all.filterNot { it.sender == sender } }
}

private data class SampleUiState(
    val messageCount: Int,
)

private class SampleViewModel(
    private val repository: MessageRepository,
) : ViewModel() {
    val state: StateFlow<SampleUiState> =
        repository
            .messages()
            .map { SampleUiState(messageCount = it.size) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), SampleUiState(messageCount = 0))

    fun onDeleteSender(sender: String) {
        viewModelScope.launch { repository.deleteFrom(sender) }
    }
}
