package com.itoolverse.sabsorted.backup

import kotlinx.coroutines.sync.Mutex

/**
 * One of each for the process, for the long work on messages. The order, everywhere: [removal], [restore], [backup],
 * then the locks of sending and downloading, then the writer lock and the databases. Receiving takes none of them.
 */
class Locks {
    val removal = Mutex()
    val restore = Mutex()
    val backup = Mutex()
}
