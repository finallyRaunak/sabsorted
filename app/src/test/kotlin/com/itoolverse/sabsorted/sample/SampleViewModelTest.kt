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
                assertEquals(SampleUiState(messageIds = emptyList()), awaitItem())

                val id = repository.receive(madeUpSms())

                assertEquals(SampleUiState(messageIds = listOf(id)), awaitItem())
            }
        }

    @Test
    fun `deleting a sender removes only that sender's messages`() =
        runTest {
            val first = repository.receive(madeUpSms { sender = phoneSender(1) })
            val second = repository.receive(madeUpSms { sender = phoneSender(2) })
            val third = repository.receive(madeUpSms { sender = phoneSender(1) })
            val viewModel = SampleViewModel(repository)

            viewModel.state.test {
                assertEquals(SampleUiState(messageIds = listOf(first, second, third)), awaitItem())

                viewModel.onDeleteSender(phoneSender(1))

                // Which messages are left, not how many: deleting the wrong ones must fail here.
                assertEquals(SampleUiState(messageIds = listOf(second)), awaitItem())
            }
        }
}

private data class StoredMessage(
    val id: Long,
    val sms: MadeUpSms,
)

private interface MessageRepository {
    fun messages(): Flow<List<StoredMessage>>

    suspend fun deleteFrom(sender: String)
}

private class FakeMessageRepository : MessageRepository {
    private val stored = MutableStateFlow(emptyList<StoredMessage>())
    private var lastId = 0L

    /** Stores the message and returns its id, as the message store would. */
    fun receive(sms: MadeUpSms): Long {
        val id = ++lastId
        stored.update { it + StoredMessage(id, sms) }
        return id
    }

    override fun messages(): Flow<List<StoredMessage>> = stored

    override suspend fun deleteFrom(sender: String) = stored.update { all -> all.filterNot { it.sms.sender == sender } }
}

// Ids, not text: screen state that is printed must not show message content.
private data class SampleUiState(
    val messageIds: List<Long>,
)

private class SampleViewModel(
    private val repository: MessageRepository,
) : ViewModel() {
    val state: StateFlow<SampleUiState> =
        repository
            .messages()
            .map { all -> SampleUiState(messageIds = all.map { it.id }) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), SampleUiState(messageIds = emptyList()))

    fun onDeleteSender(sender: String) {
        viewModelScope.launch { repository.deleteFrom(sender) }
    }
}
