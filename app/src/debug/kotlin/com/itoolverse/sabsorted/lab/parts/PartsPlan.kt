// The plan a script writes for the next process: what to do at which call of a part.

package com.itoolverse.sabsorted.lab.parts

/** [BEFORE] and [AFTER] end the process; [FALSE] answers false, 0 or null in the part's place. */
internal enum class Act { BEFORE, AFTER, FAIL, FALSE, WAIT }

/** [call] is `Part.method`; [nth] counts from 1 in the process. */
internal data class Rule(
    val act: Act,
    val call: String,
    val nth: Int,
    val waitMs: Long = 0,
)

private const val ACT = 1
private const val CALL = 2
private const val NTH = 3
private const val TIME = 4

private val LINE = Regex("""(before|after|fail|false|wait) ([A-Za-z]+\.[A-Za-z0-9_]+) ([1-9]\d*)(?: (\d+))?""")

/** One rule a line: `before Part.method 2`, or `wait Part.method 1 500`. Null when any line says nothing. */
internal fun parsePlan(text: String): List<Rule>? =
    text.lines().filter { it.isNotBlank() }.map { line ->
        ruleOf(line.trim()) ?: return null
    }

private fun ruleOf(line: String): Rule? {
    val words = LINE.matchEntire(line)?.groupValues ?: return null
    val act = Act.valueOf(words[ACT].uppercase())
    val waitMs = words[TIME].toLongOrNull()
    val nth = words[NTH].toIntOrNull()
    // A time goes with `wait` and with nothing else.
    return if (nth == null || (act == Act.WAIT) != (waitMs != null)) null else Rule(act, words[CALL], nth, waitMs ?: 0)
}
