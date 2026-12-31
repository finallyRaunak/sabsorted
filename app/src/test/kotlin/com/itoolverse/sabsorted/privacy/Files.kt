// Where the files of a test are, and which of them may hold what a message said (docs/data-model.md).

package com.itoolverse.sabsorted.privacy

import java.io.File

/**
 * The temporary folder of the test process, which the build makes its own: the made-up phones keep their files
 * under it, and so does anything that asks for a temporary file, so that one reader sees all.
 */
internal fun watchedFolder(): File = File(System.getProperty("java.io.tmpdir")!!)

// A database with what SQLite keeps beside it, the copy that replaces a damaged user.db, and the answers that are
// not yet sent with the file that replaces them.
private val RECORD = Regex("""(user\.db(\.new)?|derived\.db)(-wal|-shm|-journal)?|open_replies(\.tmp)?|reserve""")
private val FETCHED = Regex("""f\d+-\d+|a\d+""")
private val SENT = Regex("""[ap][0-9a-f-]{36}(\.tmp)?""")

/** Which marks the file at [path] may hold. */
internal fun mayHold(path: String): Set<Mark> {
    val name = path.substringAfterLast('/')
    val folder = path.substringBeforeLast('/', "").substringAfterLast('/')
    val isRecord =
        RECORD.matches(name) || folder == "incoming_hold" ||
            (folder == "mms" && FETCHED.matches(name)) || (folder == "send" && SENT.matches(name))
    return if (isRecord) EVERY_MARK else emptySet()
}
