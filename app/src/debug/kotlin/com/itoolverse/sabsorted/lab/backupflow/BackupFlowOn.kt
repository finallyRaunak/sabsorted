// `bkp-now`, `bkp-off`, `bkp-pass` and `bkp-find`: what a person does with backup, each alone, so that a script
// sees what the app does by itself.

package com.itoolverse.sabsorted.lab.backupflow

/** "Back up now", which does not touch the switch. */
internal suspend fun Call.backUpNow(): Map<String, Any?> {
    entry.backups().backUpNow()
    return mapOf("asked" to true)
}

internal suspend fun Call.switchOff(): Map<String, Any?> = mapOf("done" to entry.backups().turnOff())

/** A passphrase set with no backup run after it. */
internal suspend fun Call.passphraseOnly(): Map<String, Any?> =
    mapOf("done" to entry.backups().setPassphrase(LAB_PASSPHRASE.toCharArray(), null))

/** What the finder offers, as on a first run: how many files, and whether the person is asked for the folder. */
internal suspend fun Call.offered(): Map<String, Any?> {
    val found = entry.finder().find()
    return mapOf("offered" to found.newestFirst.size, "needsFolder" to found.needsFolder)
}
