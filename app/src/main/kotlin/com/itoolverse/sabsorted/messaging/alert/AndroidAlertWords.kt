package com.itoolverse.sabsorted.messaging.alert

import android.content.Context
import com.itoolverse.sabsorted.R

/** The words of the alerts, in the phone's language. */
class AndroidAlertWords(
    private val context: Context,
) : AlertWords {
    override fun word(word: Word): String = context.getString(resource(word))

    override fun copy(code: String): String = context.getString(R.string.alert_copy, code)

    override fun replySim(slot: Int): String = context.getString(R.string.alert_reply_sim, slot)

    override fun summary(count: Int): String =
        context.resources.getQuantityString(R.plurals.alert_summary, count, count)

    override fun notSentCount(count: Int): String =
        context.resources.getQuantityString(R.plurals.alert_not_sent_count, count, count)

    override fun lastCopyPart(part: Int): String = context.getString(R.string.alert_last_copy_part, part)

    @Suppress("CyclomaticComplexMethod") // One line for each word.
    private fun resource(word: Word): Int =
        when (word) {
            Word.UNKNOWN_SENDER -> R.string.alert_unknown_sender
            Word.NEW_MESSAGE -> R.string.alert_new_message
            Word.PICTURE -> R.string.alert_picture
            Word.PICTURE_WAITING -> R.string.alert_picture_waiting
            Word.UNREADABLE -> R.string.alert_unreadable
            Word.UNREADABLE_PICTURE -> R.string.alert_unreadable_picture
            Word.NOT_KEPT_UNREADABLE -> R.string.alert_not_kept_unreadable
            Word.NOT_KEPT_PICTURE -> R.string.alert_not_kept_picture
            Word.LAST_COPY -> R.string.alert_last_copy
            Word.POSSIBLE_SCAM -> R.string.alert_possible_scam
            Word.MOVED_TO_SPAM -> R.string.alert_moved_to_spam
            Word.COPY_CODE -> R.string.alert_copy_code
            Word.REPLY -> R.string.alert_reply
            Word.MARK_READ -> R.string.alert_mark_read
            Word.SUMMARY_TEXT -> R.string.alert_summary_text
            Word.HEADER -> R.string.alert_header
            Word.NOT_SENT -> R.string.alert_not_sent
            Word.NOT_SENT_TEXT -> R.string.alert_not_sent_text
            Word.NOT_SENT_MANY_TEXT -> R.string.alert_not_sent_many_text
            Word.MAYBE_SENT -> R.string.alert_maybe_sent
            Word.MAYBE_SENT_TEXT -> R.string.alert_maybe_sent_text
            Word.CHOOSE_SIM -> R.string.alert_choose_sim
            Word.CHOOSE_SIM_TEXT -> R.string.alert_choose_sim_text
            Word.STORAGE_REFUSED -> R.string.alert_storage_refused
            Word.STORAGE_LOW -> R.string.alert_storage_low
            Word.STORAGE_LOW_TEXT -> R.string.alert_storage_low_text
            Word.ROLE_LOST -> R.string.alert_role_lost
            Word.BACKUP_FAILED -> R.string.alert_backup_failed
            Word.BACKUP_FAILED_TEXT -> R.string.alert_backup_failed_text
            Word.BACKUP_PAUSED -> R.string.alert_backup_paused
            Word.BACKUP_PAUSED_TEXT -> R.string.alert_backup_paused_text
            Word.BACKUP_OLD -> R.string.alert_backup_old
            Word.BACKUP_OLD_TEXT -> R.string.alert_backup_old_text
            Word.BACKUP_SMALLER -> R.string.alert_backup_smaller
            Word.BACKUP_SMALLER_TEXT -> R.string.alert_backup_smaller_text
            Word.REPLY_LOST -> R.string.alert_reply_lost
            Word.EMPTY -> R.string.alert_empty
        }
}
