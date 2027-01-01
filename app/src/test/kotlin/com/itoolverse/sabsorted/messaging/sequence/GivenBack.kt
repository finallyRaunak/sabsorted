// The one known case of a text in two places: an inline reply that was refused a row and given back to the draft,
// where the process died before the answer was closed and another text then went ahead of it in the draft. The
// next start no longer finds it there and keeps it again as "Not sent". Not mended yet: giving a reply back must
// record the hand-in mark that keeping it as a draft records.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import java.io.File
import java.util.Base64

/** As the process ends: which of its inline replies are back in the draft and still open. */
internal fun World.noteGivenBack(ended: Any?) {
    val open = File(phone.folder, "open_replies").takeIf { it.isFile }?.readText() ?: return
    val fields = open.split(Regex("\\s+"))
    val seen = Seen(this)
    model.taps
        .filter { it.way == Way.REPLY && it.tappedIn === ended }
        .filter { tap -> fields.any { decoded(it) == tap.text } }
        .filter { tap -> seen.drafts.any { tap.text in it.body } }
        // Given back: no send of it is left but the one the give-back has not dropped yet.
        .filter { tap -> seen.sends.filter { it.body == tap.text }.all { it.state == SendState.DRAFT } }
        .forEach { it.isCutAfterGiveBack = true }
}

private fun decoded(field: String) = runCatching { String(Base64.getDecoder().decode(field)) }.getOrNull()

/** One draft with the text behind another, one "Not sent" send of it, and nothing handed to Android. */
internal fun isKnownDouble(
    tap: Tapped,
    drafts: List<DraftRow>,
    sends: List<SendRow>,
    isHanded: Boolean,
): Boolean {
    val draft = drafts.singleOrNull { tap.text in it.body }
    val send = sends.singleOrNull { it.body == tap.text }
    val isOnceBehind = draft != null && draft.body.split(tap.text).size == 2 && draft.body.indexOf(tap.text) > 0
    return tap.isCutAfterGiveBack && !isHanded && isOnceBehind && send?.state == SendState.FAILED
}
