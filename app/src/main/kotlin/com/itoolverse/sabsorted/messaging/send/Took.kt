package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendRow

/** What a tap on Send found in the draft. */
internal sealed interface Took {
    class Sends(
        val sends: List<SendRow>,
    ) : Took

    class Nothing(
        val why: SendStart,
    ) : Took
}

/** The draft of [chatKey] becomes the sends of [message], in one transaction: never both, never neither. */
internal suspend fun SendRecords.takeDraft(
    chatKey: String,
    owner: String,
    message: (body: String) -> Outgoing,
): Took =
    change { dao ->
        val draft = dao.draft(chatKey)
        when {
            draft?.attachmentFiles != null -> {
                Took.Nothing(SendStart.HasAttachments)
            }

            draft == null || draft.body.isBlank() -> {
                Took.Nothing(SendStart.NoDraft)
            }

            else -> {
                dao.deleteDraft(chatKey)
                Took.Sends(dao.create(message(draft.body), owner))
            }
        }
    } ?: Took.Nothing(SendStart.NotSaved)
