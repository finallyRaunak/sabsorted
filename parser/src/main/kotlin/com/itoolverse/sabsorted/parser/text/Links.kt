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
)

/** The links of a message, in the order of the text. */
internal fun linksIn(text: MessageText): List<Link> = LinkFinder(text).find()

private val SCHEMES = listOf("http://", "https://")
private const val CHUNK_BREAKS = "<>\"|।{}"
private const val TRAILING = ".,;:!?)]}>'\"-"
private const val PATH_STARTS = "/?#"
private const val LABEL_EDGES = "._-"

/** A stretch that may be an address: [host] is where the name after any `@` starts. */
private class Run(
    val start: Int,
    val host: Int,
    val end: Int,
    val www: Boolean,
)

/** Where the parts of an address end. */
internal object AddressText {
    fun isHostChar(char: Char): Boolean = WordSplitter.isWordChar(char.code) || char in "._-"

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
        val host = authority.substringAfterLast('@').takeWhile(AddressText::isHostChar).trimEnd('.', '-')
        if (host.none(Char::isLetterOrDigit)) return
        val end = AddressText.trimmedEnd(body, start, to)
        add(start, end, host, AddressText.path(body, authorityEnd, to), '@' in authority)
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

    /** Adds the link that [run] is, if it is one, and returns where it ends. */
    private fun readHost(
        run: Run,
        to: Int,
    ): Int {
        var first = run.host
        var last = run.end
        while (first < last && body[first] in LABEL_EDGES) first++
        while (last > first && body[last - 1] in LABEL_EDGES) last--
        val host = body.substring(first, last)
        val rest = AddressText.portEnd(body, run.end, to)
        // A `?` that only ends a question starts no path.
        val hasPath = rest < to && body[rest] in PATH_STARTS && AddressText.trimmedEnd(body, rest, to) > rest
        val userInfo = run.host > run.start
        // Without `www.` or a path, a name with `@` before it is an e-mail address or a payment handle.
        val address = userInfo && !hasPath && !run.www
        if (address || !DomainNames.isDomain(host, hasPath)) return run.end
        val end = if (hasPath) AddressText.trimmedEnd(body, first, to) else maxOf(rest, last)
        val path = if (hasPath) AddressText.path(body, rest, to) else ""
        add(if (userInfo) run.start else first, end, host, path, userInfo)
        return end
    }

    private fun add(
        start: Int,
        end: Int,
        host: String,
        path: String,
        userInfo: Boolean,
    ) {
        val words = wordsOver(start, end)
        if (!words.isEmpty()) found.add(Link(words, host.lowercase(), path, userInfo))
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
