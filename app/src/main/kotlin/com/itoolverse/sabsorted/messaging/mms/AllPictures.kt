package com.itoolverse.sabsorted.messaging.mms

/**
 * The picture messages a start and the person see to: [downloads] for those received, and [recoverSends] for
 * those of ours that an ended process left.
 */
class AllPictures(
    private val recoverSends: suspend () -> Unit,
    private val downloads: Pictures,
) : Pictures by downloads {
    override suspend fun recover() {
        alone { recoverSends() }
        downloads.recover()
    }
}
