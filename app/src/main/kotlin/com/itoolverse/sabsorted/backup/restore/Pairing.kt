// Which message of a file the phone already has (DATA-31, DATA-42). What is left unpaired is added. Every rule
// here errs towards adding: a message twice can be seen and deleted, one taken for another is gone. Nor is a
// message hidden on a guess: where a record does not hold the whole of its message, only the print it claims for
// the whole one, borne out by all it does hold, says that a message of the phone is certainly it.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.exactParties
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.isCompatible
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

private const val PAGE = 500
private const val SECOND = 1_000L

// In the place of an id: the message was there and is not any more.
private const val GONE = -1

// More messages than this that could be one record are beyond telling apart.
private const val MOST_CANDIDATES = 32

// Half of a character pair, which a long text in a file cannot hold: it has the replacement character there.
private val HALF = Regex("\\p{Cs}")

/** One way a record and a message of the phone are alike: what of the record against which column of the phone. */
private class Likeness(
    val mine: String,
    val theirs: String,
    val isCut: Boolean,
    /** Not certainly the same message: it counts as there, and gets nothing that hides it. */
    val isCompatibleOnly: Boolean,
)

// In this order, each over the whole file: no record takes by a weaker likeness what another is by a stronger one.
private val LIKENESSES =
    listOf(
        Likeness("claim", "print", isCut = true, isCompatibleOnly = false),
        Likeness("bare", "bare", isCut = false, isCompatibleOnly = false),
        Likeness("print", "xml_print", isCut = false, isCompatibleOnly = false),
        Likeness("print", "print", isCut = true, isCompatibleOnly = true),
        Likeness("bare", "bare", isCut = true, isCompatibleOnly = true),
        Likeness("print", "xml_print", isCut = true, isCompatibleOnly = true),
    )

internal class StoreSilent : Exception()

internal fun <T> StoreAnswer<T>.orSilent(): T = (this as? StoreAnswer.Rows)?.value ?: throw StoreSilent()

/** How a record's message is found on the phone. */
internal class Partner(
    val ref: MessageRef,
    val isCompatibleOnly: Boolean,
)

/** What a pairing asks of the phone. [xmlKeeps] is set only for an XML file. */
internal class PairingRules(
    val own: OwnNumbers,
    val formatter: NumberFormatter,
    val xmlKeeps: ((String) -> String)?,
    val recipe: Int?,
)

/**
 * [readPhone] first, then [take] for each message of the file in its order, then [finish]. Holds nothing of the
 * messages in memory beyond the page at hand.
 */
@Suppress("TooManyFunctions") // One for each rule of pairing.
internal class Pairing(
    private val store: MessageStore,
    private val scratch: Scratch,
    private val rules: PairingRules,
) {
    // By the message that stands for the identical ones. Kept, so that many identical ones are not read for each.
    private val areAlone = HashMap<Pair<String, Long>, Boolean>()

    suspend fun readPhone() {
        MessageKind.entries.forEach { kind ->
            var after = Long.MIN_VALUE
            while (true) {
                val stubs = store.stubs(kind, after, PAGE).orSilent()
                if (stubs.isEmpty()) break
                after = stubs.last().ref.id
                // A draft is not the message of the file, whatever it says.
                read(stubs.map { it.ref }).filter { it.box != MessageBox.DRAFT }.forEach(::note)
            }
        }
    }

    private suspend fun read(refs: List<MessageRef>) = if (refs.isEmpty()) emptyList() else store.read(refs).orSilent()

    private fun note(message: StoredMessage) {
        val prints = printsOf(message, rules.own)
        val asXml = rules.xmlKeeps?.let { printsOf(asFromXml(message, it), rules.own).exact }
        scratch.run(
            "INSERT OR REPLACE INTO phone (kind, id, print, bare, xml_print, fp, date_ms) VALUES (?, ?, ?, ?, ?, ?, ?)",
            message.ref.kind.name,
            message.ref.id,
            prints.exact,
            bareOf(message),
            asXml,
            printsOf(message.evened(), rules.own).fingerprint,
            message.dateMs,
        )
    }

    // The exact print with no address taken for an address that is empty.
    private fun bareOf(message: StoredMessage) =
        printsOf(
            StoredMessage(
                message.ref,
                message.box,
                message.parties.filter { it.address.isNotEmpty() },
                message.body,
                message.dateMs,
                message.dateSentMs,
                message.isRead,
                message.subId,
                message.threadId,
                message.subject,
                message.parts,
                message.notice,
            ),
            rules.own,
        ).exact

    /** The prints of the content the file holds of [message]: what an added copy of it has. */
    suspend fun take(message: FileMessage) {
        if (scratch.number("SELECT 1 FROM file WHERE n = ?", message.n) != null) {
            throw BackupFileException(FileProblem.DAMAGED)
        }
        val stored = message.message
        val kind = stored.ref.kind.name
        val prints = printsOf(stored, rules.own)
        val claimed = (message.record as? BackupRecord.Mms)?.exactPrint
        val isPartial = message.leftOut.isNotEmpty() || message.moreLeftOut > 0
        val isAltered = claimed != null && stored.parts.any { it.text?.contains('\uFFFD') == true }
        val isCut = isPartial || isAltered
        val claim =
            claimed
                ?.takeIf { isCut && rules.recipe == PRINT_RECIPE }
                ?.takeIf { isBorneOut(it, message) }
        scratch.run(
            "INSERT INTO file (n, kind, fp, print, bare, claim, cut) VALUES (?, ?, ?, ?, ?, ?, ?)",
            message.n,
            kind,
            printsOf(stored.evened(), rules.own).fingerprint,
            prints.exact,
            bareOf(stored),
            claim,
            isCut,
        )
        // A whole record that is a message of the phone to the letter: nothing comes before that.
        if (!isCut) pairByPrint(message.n, kind, "print", prints.exact, isCompatibleOnly = false)
        // One whose claim is borne out has its message. Looking for fits as well would read every picture of its
        // second again for each record of that second.
        if (isPartial && claim == null) noteFits(message)
        noteCompatible(message)
    }

    // The n-th of identical messages in the file takes the n-th by id on the phone.
    private fun pairByPrint(
        n: Int,
        kind: String,
        column: String,
        print: String,
        isCompatibleOnly: Boolean,
    ) {
        val id =
            scratch.number("SELECT MIN(id) FROM phone WHERE kind = ? AND $column = ? AND paired = 0", kind, print)
                ?: return
        pair(n, kind, id, isCompatibleOnly)
    }

    // A print the file claims for a whole message counts only where the message of the phone that has it holds all
    // the record holds. One of another recipe, or borne out by nothing here, is no print at all.
    private suspend fun isBorneOut(
        claim: String,
        message: FileMessage,
    ): Boolean {
        val id = scratch.number("SELECT id FROM phone WHERE kind = 'MMS' AND print = ? LIMIT 1", claim)
        val found = id?.let { read(listOf(MessageRef(MessageKind.MMS, it))).singleOrNull() }
        return found != null && agrees(found, message)
    }

    private fun agrees(
        phone: StoredMessage,
        message: FileMessage,
    ): Boolean {
        val parts =
            phone.parts.map { part ->
                val text = part.text?.replace(HALF, "\uFFFD")
                StoredPart(part.index, part.contentType, text, part.byteLength, part.sha256)
            }
        return Math.floorDiv(phone.dateMs, SECOND) == Math.floorDiv(message.message.dateMs, SECOND) &&
            sameOutside(phone, message) &&
            holds(parts, message)
    }

    private fun pair(
        n: Int,
        kind: String,
        id: Long,
        isCompatibleOnly: Boolean,
    ) {
        scratch.run("UPDATE file SET pair_id = ?, is_compatible = ? WHERE n = ?", id, isCompatibleOnly, n)
        scratch.run("UPDATE phone SET paired = 1 WHERE kind = ? AND id = ?", kind, id)
    }

    // Compared with the texts evened, so that a message a store keeps in another form is not added again. Of
    // identical messages of the phone one stands for all.
    private suspend fun noteCompatible(message: FileMessage) {
        val kind = message.message.ref.kind
        val wanted = message.message.evened()
        val prints = printsOf(wanted, rules.own)
        val ids = standIns(kind, prints.fingerprint)
        if (ids.size > MOST_CANDIDATES) {
            scratch.run("INSERT INTO crowded (kind, fp) VALUES (?, ?)", kind.name, prints.fingerprint)
            return
        }
        val note =
            MessageDecisionRow(
                kind = kind,
                providerId = null,
                fingerprint = prints.fingerprint,
                exactPrint = prints.exact,
                recipe = PRINT_RECIPE,
                dateMs = wanted.dateMs,
                changeSeq = 0,
            )
        read(ids.map { MessageRef(kind, it) })
            .filter { isCompatible(it.evened(), note, rules.own, rules.formatter) }
            .forEach {
                scratch.run(
                    "INSERT INTO compatible (n, kind, id) VALUES (?, ?, ?)",
                    message.n,
                    kind.name,
                    it.ref.id,
                )
            }
    }

    // One id for each print with [fingerprint] that has a message left, the same one for every record. Each print
    // is stepped to by the index, so that identical messages are not gone through for each record.
    private fun standIns(
        kind: MessageKind,
        fingerprint: String,
    ): List<Long> {
        val ids = mutableListOf<Long>()
        var after = ""
        while (ids.size <= MOST_CANDIDATES) {
            val print =
                scratch
                    .rows(
                        "SELECT print FROM phone WHERE kind = ? AND fp = ? AND print > ? ORDER BY print LIMIT 1",
                        kind.name,
                        fingerprint,
                        after,
                    ) { it.getText(0) }
                    .firstOrNull() ?: break
            after = print
            val left = "SELECT 1 FROM phone WHERE kind = ? AND print = ? AND paired = 0 LIMIT 1"
            if (scratch.number(left, kind.name, print) != null) {
                val first = "SELECT id FROM phone WHERE kind = ? AND fp = ? AND print = ? ORDER BY id LIMIT 1"
                ids += checkNotNull(scratch.number(first, kind.name, fingerprint, print))
            }
        }
        return ids
    }

    // A message of which the file lacks parts has another print on the phone. It is told by all it does hold.
    private suspend fun noteFits(message: FileMessage) {
        val wanted = message.message
        val second = Math.floorDiv(wanted.dateMs, SECOND) * SECOND
        var after = Long.MIN_VALUE
        while (true) {
            val ids =
                scratch.rows(
                    "SELECT id FROM phone WHERE kind = 'MMS' AND date_ms >= ? AND date_ms < ? AND paired = 0 " +
                        "AND +id > ? ORDER BY +id LIMIT $PAGE",
                    second,
                    second + SECOND,
                    after,
                ) { it.getLong(0) }
            if (ids.isEmpty()) return
            after = ids.last()
            read(ids.map { MessageRef(MessageKind.MMS, it) })
                .filter { fits(it, message) }
                .forEach { scratch.run("INSERT INTO fit (n, id) VALUES (?, ?)", message.n, it.ref.id) }
        }
    }

    private fun fits(
        phone: StoredMessage,
        message: FileMessage,
    ): Boolean {
        val forms = listOfNotNull(phone, rules.xmlKeeps?.let { asFromXml(phone, it) })
        return forms.any { sameOutside(it, message) && holds(it.parts, message) }
    }

    private fun sameOutside(
        phone: StoredMessage,
        message: FileMessage,
    ): Boolean {
        val wanted = message.message
        return phone.box.isIncoming == wanted.box.isIncoming &&
            phone.subject.orEmpty() == wanted.subject.orEmpty() &&
            partiesOf(phone) == partiesOf(wanted)
    }

    private fun partiesOf(message: StoredMessage) = exactParties(message, rules.own).map { it.role to it.address }

    // Every part the file holds is there, the others are of the types it names, and there are no more.
    private fun holds(
        parts: List<StoredPart>,
        message: FileMessage,
    ): Boolean {
        if (parts.size != message.message.parts.size + message.leftOut.size + message.moreLeftOut) return false
        val rest = parts.toMutableList()
        val hasContent =
            message.message.parts.all { wanted ->
                val found = rest.indexOfFirst { it.isSameAs(wanted) }
                if (found >= 0) rest.removeAt(found)
                found >= 0
            }
        return hasContent &&
            message.leftOut.all { wanted ->
                val found = rest.indexOfFirst { it.contentType == wanted.type }
                if (found >= 0) rest.removeAt(found)
                found >= 0
            }
    }

    private fun StoredPart.isSameAs(other: StoredPart) =
        contentType == other.contentType && text == other.text && sha256 == other.sha256

    fun finish() {
        LIKENESSES.forEach(::pairAll)
        eachUnpaired("fit", ::pairFit)
        eachUnpaired("compatible", ::pairCompatible)
    }

    private fun pairAll(likeness: Likeness) {
        var after = 0L
        while (true) {
            val found =
                scratch.rows(
                    "SELECT n, kind, ${likeness.mine} FROM file f WHERE n > ? AND pair_id IS NULL AND cut = ? " +
                        "AND EXISTS (SELECT 1 FROM phone p WHERE p.kind = f.kind " +
                        "AND p.${likeness.theirs} = f.${likeness.mine} AND p.paired = 0) ORDER BY n LIMIT $PAGE",
                    after,
                    likeness.isCut,
                ) { Triple(it.getLong(0), it.getText(1), it.getText(2)) }
            if (found.isEmpty()) return
            after = found.last().first
            found.forEach { (n, kind, print) ->
                pairByPrint(n.toInt(), kind, likeness.theirs, print, likeness.isCompatibleOnly)
            }
        }
    }

    private fun eachUnpaired(
        table: String,
        work: (Int) -> Unit,
    ) {
        var after = 0L
        while (true) {
            // CROSS JOIN keeps the first table outside, so that the search stops at the first one found.
            val n =
                scratch.number(
                    "SELECT t.n FROM $table t CROSS JOIN file f ON f.n = t.n " +
                        "WHERE t.n > ? AND f.pair_id IS NULL ORDER BY t.n LIMIT 1",
                    after,
                ) ?: return
            after = n
            work(n.toInt())
        }
    }

    // Only when it cannot be another: one message fits, or all that fit are identical. What was left out cannot
    // be compared, so the one it pairs with is not certainly it.
    private fun pairFit(n: Int) {
        val unpaired = "FROM fit t CROSS JOIN phone p ON p.kind = 'MMS' AND p.id = t.id WHERE t.n = ? AND p.paired = 0"
        if (scratch.number("SELECT COUNT(DISTINCT p.print) $unpaired", n) != 1L) return
        val id = checkNotNull(scratch.number("SELECT MIN(p.id) $unpaired", n))
        pair(n, MessageKind.MMS.name, id, isCompatibleOnly = true)
    }

    // Only when each is the other's single candidate. Identical SMS on both sides are as good as one, and pair in
    // order.
    private fun pairCompatible(n: Int) {
        val (kind, fingerprint) =
            scratch.rows("SELECT kind, fp FROM file WHERE n = ?", n) { it.getText(0) to it.getText(1) }.single()
        if (scratch.number("SELECT 1 FROM crowded WHERE kind = ? AND fp = ?", kind, fingerprint) != null) return
        val (standIn, print) = onlyCandidate(n) ?: return
        val isSms = kind == MessageKind.SMS.name
        // Two are enough to know whether there is one: identical ones are not counted through for each record.
        val unpaired =
            scratch.rows(
                "SELECT id FROM phone WHERE kind = ? AND print = ? AND paired = 0 ORDER BY id LIMIT 2",
                kind,
                print,
            ) { it.getLong(0) }
        val isOne = isSms || unpaired.size == 1
        if (isOne && areAlone.getOrPut(kind to standIn) { isAlone(kind, standIn, isSms) }) {
            pair(n, kind, unpaired.first(), isCompatibleOnly = true)
        }
    }

    // The stand-in and print of the one message record [n] could be, where that is one and some of it is left.
    private fun onlyCandidate(n: Int): Pair<Long, String>? =
        scratch
            .rows(
                "SELECT t.id, p.print FROM compatible t CROSS JOIN phone p ON p.kind = t.kind AND p.id = t.id " +
                    "WHERE t.n = ? AND EXISTS (SELECT 1 FROM phone q WHERE q.kind = p.kind " +
                    "AND q.print = p.print AND q.paired = 0) LIMIT 2",
                n,
            ) { it.getLong(0) to it.getText(1) }
            .singleOrNull()

    // Whether all records that want this one are one, or for SMS identical. Those paired already want no other.
    private fun isAlone(
        kind: String,
        id: Long,
        isSms: Boolean,
    ): Boolean {
        val counted = if (isSms) "DISTINCT f.print" else "*"
        return scratch.number(
            "SELECT COUNT($counted) FROM compatible t CROSS JOIN file f ON f.n = t.n " +
                "WHERE t.kind = ? AND t.id = ? AND f.pair_id IS NULL",
            kind,
            id,
        ) == 1L
    }

    /** The last messages of a damaged file may be cut, and do not count. */
    fun keepFirst(messages: Int) {
        val last =
            scratch.number("SELECT n FROM file ORDER BY n LIMIT 1 OFFSET ?", messages) ?: return
        listOf("file", "compatible", "fit").forEach { scratch.run("DELETE FROM $it WHERE n >= ?", last) }
    }

    /** Record [n] has been added as [message]; [isChanged] where the store holds it in another form. */
    fun added(
        n: Int,
        message: StoredMessage,
        isChanged: Boolean = false,
    ) {
        note(message)
        // The id was paired before it got this message: that message is gone, and its record's choices with it.
        scratch.run(
            "UPDATE file SET pair_id = $GONE, is_compatible = 0 WHERE kind = ? AND pair_id = ?",
            message.ref.kind.name,
            message.ref.id,
        )
        pair(n, message.ref.kind.name, message.ref.id, isCompatibleOnly = isChanged)
    }

    /** The exact print the phone's message [ref] had when it was paired or added. */
    fun phonePrintOf(ref: MessageRef): String? =
        scratch
            .rows("SELECT print FROM phone WHERE kind = ? AND id = ?", ref.kind.name, ref.id) { it.getText(0) }
            .firstOrNull()

    /** Whether record [n] has, or had in this run, its message on the phone. */
    fun isPaired(n: Int): Boolean = scratch.number("SELECT 1 FROM file WHERE n = ? AND pair_id IS NOT NULL", n) != null

    fun paired(): Int = count("SELECT COUNT(*) FROM file WHERE pair_id IS NOT NULL")

    fun partnerOf(n: Int): Partner? =
        scratch
            .rows("SELECT kind, pair_id, is_compatible FROM file WHERE n = ? AND pair_id > $GONE", n) {
                Partner(MessageRef(MessageKind.valueOf(it.getText(0)), it.getLong(1)), it.getLong(2) != 0L)
            }.firstOrNull()

    /** The print of the content the file holds of record [n], null when there is no such message. */
    fun printOf(n: Int): String? = scratch.rows("SELECT print FROM file WHERE n = ?", n) { it.getText(0) }.firstOrNull()

    fun inFile(): Int = count("SELECT COUNT(*) FROM file")

    fun toAdd(): Int = count("SELECT COUNT(*) FROM file WHERE pair_id IS NULL")

    private fun count(sql: String) = scratch.number(sql)?.toInt() ?: 0
}
