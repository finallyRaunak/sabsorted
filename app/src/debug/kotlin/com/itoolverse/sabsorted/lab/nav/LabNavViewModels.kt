// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

/** One ViewModel that was made, for the tests to tell instances apart. */
data class LabNavInstance(
    val number: Int,
    val chatId: Long?,
    val messageId: Long?,
)

/** What has been made and cleared in this process. */
object LabNavProbe {
    private val numbers = AtomicInteger()
    val made = CopyOnWriteArrayList<LabNavInstance>()
    val cleared = CopyOnWriteArrayList<Int>()

    fun made(
        chatId: Long? = null,
        messageId: Long? = null,
    ): Int {
        val number = numbers.incrementAndGet()
        made += LabNavInstance(number, chatId, messageId)
        return number
    }
}

/** A ViewModel of one screen entry. */
abstract class LabEntryViewModel(
    chatId: Long? = null,
    messageId: Long? = null,
) : ViewModel() {
    val number = LabNavProbe.made(chatId, messageId)

    override fun onCleared() {
        LabNavProbe.cleared += number
    }
}

@HiltViewModel
class LabListViewModel
    @Inject
    constructor() : LabEntryViewModel()

@HiltViewModel(assistedFactory = LabChatViewModel.Factory::class)
class LabChatViewModel
    @AssistedInject
    constructor(
        @Assisted val chatId: Long,
        private val saved: SavedStateHandle,
    ) : LabEntryViewModel(chatId) {
        /**
         * How much was typed, kept in the saved state of this entry alone, to show how long that
         * lasts. A length, not the text: the text is saved in one place only.
         */
        var typedHere by mutableIntStateOf(saved[TYPED] ?: 0)
            private set

        fun typed(length: Int) {
            typedHere = length
            saved[TYPED] = length
        }

        @AssistedFactory
        interface Factory {
            fun create(chatId: Long): LabChatViewModel
        }

        private companion object {
            const val TYPED = "typed"
        }
    }

@HiltViewModel(assistedFactory = LabMessageViewModel.Factory::class)
class LabMessageViewModel
    @AssistedInject
    constructor(
        @Assisted("chat") val chatId: Long,
        @Assisted("message") val messageId: Long,
    ) : LabEntryViewModel(chatId, messageId) {
        @AssistedFactory
        interface Factory {
            fun create(
                @Assisted("chat") chatId: Long,
                @Assisted("message") messageId: Long,
            ): LabMessageViewModel
        }
    }

/**
 * The half-typed text of each chat, owned by the activity and not by a screen, so that replacing
 * the screens leaves it. It is in the activity's saved state: it outlives the process, not the
 * task. A real app keeps drafts on disk.
 */
@HiltViewModel
class LabDraftsViewModel
    @Inject
    constructor(
        private val saved: SavedStateHandle,
    ) : ViewModel() {
        private val typed = mutableStateMapOf<Long, String>()

        fun text(chatId: Long): String = typed[chatId] ?: saved.get<String>(key(chatId)).orEmpty()

        fun type(
            chatId: Long,
            text: String,
        ) {
            typed[chatId] = text
            if (text.isEmpty()) saved.remove<String>(key(chatId)) else saved[key(chatId)] = text
        }

        private fun key(chatId: Long) = "draft_$chatId"
    }
