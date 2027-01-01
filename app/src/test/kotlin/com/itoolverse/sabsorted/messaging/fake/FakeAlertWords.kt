// Words that say which they are, so that a test reads what was asked for.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertWords
import com.itoolverse.sabsorted.messaging.alert.Word

class FakeAlertWords : AlertWords {
    override fun word(word: Word) = "<${word.name}>"

    override fun copy(code: String) = "<copy $code>"

    override fun replySim(slot: Int) = "<reply SIM $slot>"

    override fun summary(count: Int) = "<$count more>"

    override fun notSentCount(count: Int) = "<$count not sent>"

    override fun lastCopyPart(part: Int) = "<only copy, part $part>"
}
