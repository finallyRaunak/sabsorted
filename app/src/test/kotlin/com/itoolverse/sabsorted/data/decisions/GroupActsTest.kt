// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GroupActsTest {
    @get:Rule val world = DecisionWorld()

    private val repo get() = world.repo

    private suspend fun ready() {
        world.seed()
        world.catchUp.run()
    }

    private suspend fun chatOf(ref: MessageRef) = world.rowOf(ref).chatKey

    private suspend fun keyOf(ref: MessageRef) = checkNotNull(world.rowOf(ref).senderKey)

    private suspend fun liveSenderRules() =
        world.user
            .dao()
            .spamRules()
            .filter { it.ruleType == SpamRuleType.SENDER && it.removedAt == null }

    @Test
    fun markingASentPictureMessageMakesNoRuleForOneself() =
        runBlocking {
            ready()
            val own = phoneSender(9)
            world.ownNumbers = OwnNumbers(listOf(own))
            world.restart()
            val parties = listOf(Party(PartyRole.TO, own), Party(PartyRole.TO, phoneSender(2)))
            world.store.add(storedMms(parties = parties, box = MessageBox.SENT))

            repo.markSpam("PHONE_NUMBER:" + phoneSender(2))

            assertTrue(liveSenderRules().map { it.value } == listOf("PHONE_NUMBER:" + phoneSender(2)))
        }

    @Test
    fun blockingAGroupMemberMovesOnlyWhatThatMemberSent() =
        runBlocking {
            ready()
            val members = listOf(phoneSender(1), phoneSender(2))

            fun from(
                id: Long,
                sender: String,
                other: String,
            ) = storedMms(id = id, parties = listOf(Party(PartyRole.FROM, sender), Party(PartyRole.TO, other)))
            val first = world.receive(from(1, members[0], members[1]))
            val second = world.receive(from(2, members[1], members[0]))

            repo.setOnList(keyOf(first), SenderList.BLOCKED, true)

            assertTrue(chatOf(first) == chatOf(second))
            assertEquals(MessagePlace.BLOCKED, world.placeOf(first))
            assertEquals(MessagePlace.INBOX, world.placeOf(second))
        }

    @Test
    fun markingAGroupMakesNoRuleForAMember() =
        runBlocking {
            ready()
            val member = phoneSender(1)
            val group =
                world.receive(
                    storedMms(parties = listOf(Party(PartyRole.FROM, member), Party(PartyRole.TO, phoneSender(2)))),
                )

            repo.markSpam(chatOf(group))

            assertEquals(MessagePlace.SPAM, world.placeOf(group))
            assertTrue(
                world.user
                    .dao()
                    .spamRules()
                    .isEmpty(),
            )
            repo.notSpam(listOf(world.handle(group)))
            assertEquals(MessagePlace.INBOX, world.placeOf(group))
            assertTrue(
                world.user
                    .dao()
                    .senderRules()
                    .isEmpty(),
            )
        }
}
