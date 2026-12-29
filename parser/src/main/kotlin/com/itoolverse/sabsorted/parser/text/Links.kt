// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/** A link of RULE-9. [host] is lower case and has no port; [path] has no query or fragment. */
internal class Link(
    val words: IntRange,
    val host: String,
    val path: String,
    val hasUserInfo: Boolean,
    /** Written without a scheme, `www.` or a path. */
    val isBare: Boolean,
)

/** The links of a message, in the order of the text. */
internal fun linksIn(text: MessageText): List<Link> = LinkFinder(text).find()

private val SCHEMES = listOf("http://", "https://")
private const val CHUNK_BREAKS = "<>\"|।{}"
private const val TRAILING = ".,;:!?)]}>'\"-”…*_~"

// Devanagari to Sinhala: the blocks of the scripts of India and its neighbours.
private const val INDIC_FIRST = '\u0900'
private const val INDIC_LAST = '\u0DFF'
private const val LATIN_END = '\u0250'
private const val PATH_STARTS = "/?#"
private const val LABEL_EDGES = "._-"
private const val IPV6_CHARS = "0123456789abcdefABCDEF:."

/** A stretch that may be an address: [host] is where the name after any `@` starts. */
private class Run(
    val start: Int,
    val host: Int,
    val end: Int,
    val www: Boolean,
) {
    val hasUserInfo: Boolean get() = host > start
}

/** Where the parts of an address end. */
internal object AddressText {
    fun isHostChar(char: Char): Boolean = WordSplitter.isWordChar(char.code) || char in "._-"

    /** The IPv6 address that [server] writes in brackets, or null when it writes none. */
    fun bracketed(server: String): String? {
        val inside = server.substringAfter('[', "").substringBefore(']', "")
        val address = inside.count { it == ':' } > 1 && inside.all { it in IPV6_CHARS }
        return inside.takeIf { server.startsWith('[') && address }
    }

    fun runEnd(
        body: String,
        from: Int,
        to: Int,
    ): Int {
        var at = from
        while (at < to && isHostChar(body[at])) at++
        return at
    }

    fun portEnd(
        body: String,
        at: Int,
        to: Int,
    ): Int {
        if (at >= to || body[at] != ':') return at
        var end = at + 1
        while (end < to && body[end].isDigit()) end++
        return if (end > at + 1) end else at
    }

    /** [to] without the punctuation that ends a sentence or closes a bracket. */
    fun trimmedEnd(
        body: String,
        from: Int,
        to: Int,
    ): Int {
        var end = to
        while (end > from && body[end - 1] in TRAILING) end--
        return end
    }

    // A `?` that only ends a question starts no path.
    fun startsPath(
        body: String,
        at: Int,
        to: Int,
    ): Boolean = at < to && body[at] in PATH_STARTS && trimmedEnd(body, at, to) > at

    /** The path that starts at [from], without query or fragment; empty when none starts there. */
    fun path(
        body: String,
        from: Int,
        to: Int,
    ): String {
        if (from >= to || body[from] != '/') return ""
        var end = from
        while (end < to && body[end] != '?' && body[end] != '#') end++
        return body.substring(from, trimmedEnd(body, from + 1, end))
    }
}

// Hindi, Bengali, Tamil and others are often written against an address without a space, which then
// belongs to neither.
private fun scriptsMeet(
    left: Char,
    right: Char,
): Boolean = (isLatin(left) && isIndic(right)) || (isIndic(left) && isLatin(right))

private fun isLatin(char: Char): Boolean = char < LATIN_END && char.isLetter()

// Letters and vowel signs; the danda is a chunk break of its own.
private fun isIndic(char: Char): Boolean = char in INDIC_FIRST..INDIC_LAST && WordSplitter.isWordChar(char.code)

private class LinkFinder(
    private val text: MessageText,
) {
    private val body = text.cased
    private val found = ArrayList<Link>()

    fun find(): List<Link> {
        var from = 0
        for (at in 0..body.length) {
            if (at == body.length || breaks(body[at])) {
                if (at > from) readChunk(from, at)
                from = at + 1
            } else if (at > from && scriptsMeet(body[at - 1], body[at])) {
                readChunk(from, at)
                from = at
            }
        }
        return found
    }

    private fun breaks(char: Char): Boolean = char == ' ' || char == '\n' || char in CHUNK_BREAKS

    // A chunk is a stretch of the text that one address cannot leave.
    private fun readChunk(
        from: Int,
        to: Int,
    ) {
        val chunk = body.substring(from, to)
        var scheme = -1
        var length = 0
        for (candidate in SCHEMES) {
            val at = chunk.indexOf(candidate, ignoreCase = true)
            if (at >= 0 && (scheme < 0 || at < scheme)) {
                scheme = at
                length = candidate.length
            }
        }
        if (scheme < 0) {
            readBare(from, to)
        } else {
            readBare(from, from + scheme)
            readAddress(from + scheme, from + scheme + length, to)
        }
    }

    // What follows a scheme is an address whatever it ends in.
    private fun readAddress(
        start: Int,
        from: Int,
        to: Int,
    ) {
        var authorityEnd = from
        while (authorityEnd < to && body[authorityEnd] !in PATH_STARTS) authorityEnd++
        val authority = body.substring(from, authorityEnd)
        val server = authority.substringAfterLast('@')
        val host =
            AddressText.bracketed(server)
                ?: server.takeWhile(AddressText::isHostChar).trimEnd('.', '-', '_')
        if (host.none(Char::isLetterOrDigit)) return
        val end = AddressText.trimmedEnd(body, start, to)
        add(start until end, host, AddressText.path(body, authorityEnd, to), '@' in authority, isBare = false)
    }

    // Addresses without a scheme: `www.` or a domain name.
    private fun readBare(
        from: Int,
        to: Int,
    ) {
        var at = from
        while (at < to) {
            if (!AddressText.isHostChar(body[at])) {
                at++
                continue
            }
            var start = at
            var end = AddressText.runEnd(body, at, to)
            while (end < to && body[end] == '@') {
                start = end + 1
                end = AddressText.runEnd(body, start, to)
            }
            val www = body.startsWith("www.", at, ignoreCase = true)
            val run = Run(at, start, end, www)
            at = maxOf(readHost(run, to), end, at + 1)
        }
    }

    // A point, hyphen or underscore at either end belongs to the writing around the name.
    private fun withoutEdges(
        from: Int,
        to: Int,
    ): Pair<Int, Int> {
        var first = from
        var last = to
        while (first < last && body[first] in LABEL_EDGES) first++
        while (last > first && body[last - 1] in LABEL_EDGES) last--
        return first to last
    }

    /** Adds the link that [run] is, if it is one, and returns where it ends. */
    private fun readHost(
        run: Run,
        to: Int,
    ): Int {
        val (first, last) = withoutEdges(run.host, run.end)
        val host = body.substring(first, last)
        val rest = AddressText.portEnd(body, run.end, to)
        val hasPath = AddressText.startsPath(body, rest, to)
        // Without `www.` or a path, a name with `@` before it is an e-mail address or a payment handle.
        val address = run.hasUserInfo && !hasPath && !run.www
        val length = if (address) 0 else DomainNames.domainLength(host, hasPath)
        val start = if (run.hasUserInfo) run.start else first
        return when {
            length == 0 -> {
                run.end
            }

            // Words glued after the name take the port and the path with them.
            length < host.length -> {
                add(start until first + length, host.substring(0, length), "", run.hasUserInfo, isBare = !run.www)
                run.end
            }

            else -> {
                val end = if (hasPath) AddressText.trimmedEnd(body, first, to) else maxOf(rest, last)
                val path = if (hasPath) AddressText.path(body, rest, to) else ""
                add(start until end, host, path, run.hasUserInfo, isBare = !hasPath && !run.www)
                end
            }
        }
    }

    private fun add(
        at: IntRange,
        host: String,
        path: String,
        userInfo: Boolean,
        isBare: Boolean,
    ) {
        val words = wordsOver(at.first, at.last + 1)
        if (!words.isEmpty()) found.add(Link(words, host.lowercase(), path, userInfo, isBare))
    }

    // The words that have a character between the two offsets.
    private fun wordsOver(
        start: Int,
        end: Int,
    ): IntRange {
        var low = 0
        var high = text.words.size
        while (low < high) {
            val middle = (low + high) / 2
            if (text.words[middle].end <= start) low = middle + 1 else high = middle
        }
        var after = low
        while (after < text.words.size && text.words[after].start < end) after++
        return low until after
    }
}
