// A small reader of XML, our own for three reasons: Android's parser cannot run in JVM tests, the parsers both
// sides have refuse the emoji other tools write, and data of many megabytes must not be held as one string.
// It knows elements and attributes only. A document type is refused, so no entity beyond the five of XML and
// numbered characters exists.

package com.itoolverse.sabsorted.backup.xml

/** The markup is not whole or not well formed. */
internal class XmlBroken : RuntimeException()

/** Something this reader will not take on: a document type, another encoding. */
internal class XmlRefused : RuntimeException()

internal class XmlOverLimit : RuntimeException()

/** [plain] says that no reference was used, which tells the word other tools write for "nothing". */
internal class XmlValue(
    val text: String,
    val plain: Boolean,
)

/** Takes a value piece by piece in place of keeping it. */
internal interface ValueSink {
    fun add(
        char: Char,
        plain: Boolean,
    )

    /** The value alone is past what one element may take. */
    fun tooLong()
}

internal sealed interface XmlEvent {
    class Start(
        val name: String,
        val attributes: Map<String, XmlValue>,
        /** Characters of the values in [attributes]. */
        val kept: Int,
        /** Some values were too long to keep and are missing. */
        val cut: Boolean,
    ) : XmlEvent

    data object End : XmlEvent
}

internal class XmlPull(
    private val chars: XmlChars,
    private val limits: XmlLimits,
    private val sinkFor: (element: String, attribute: String) -> ValueSink?,
) {
    private val open = ArrayList<String>()
    private var rootSeen = false
    private var closing = false

    init {
        if (chars.peek() == '\uFEFF'.code) chars.read()
    }

    /** The next start or end of an element, or null when the document is whole and over. */
    fun next(): XmlEvent? {
        if (closing) {
            closing = false
            return leave()
        }
        var event: XmlEvent? = null
        var char = chars.read()
        while (event == null && char != END) {
            if (char == '<'.code) {
                event = markup()
            } else if (open.isEmpty() && !isSpace(char)) {
                throw XmlBroken()
            }
            if (event == null) char = chars.read()
        }
        if (event == null && (!rootSeen || open.isNotEmpty())) throw XmlBroken()
        return event
    }

    private fun leave(): XmlEvent {
        open.removeAt(open.lastIndex)
        return XmlEvent.End
    }

    private fun markup(): XmlEvent? =
        when (chars.peek()) {
            '?'.code -> chars.instruction().let { null }
            '!'.code -> chars.declaration(inRoot = open.isNotEmpty()).let { null }
            '/'.code -> endTag()
            else -> startTag()
        }

    private fun endTag(): XmlEvent {
        chars.read()
        val name = chars.name(limits.nameChars)
        chars.space()
        if (chars.need() != '>' || open.lastOrNull() != name) throw XmlBroken()
        return leave()
    }

    private fun startTag(): XmlEvent {
        if (rootSeen && open.isEmpty()) throw XmlBroken()
        chars.limit(limits.elementChars)
        val name = chars.name(limits.nameChars)
        if (open.size >= limits.depth) throw XmlOverLimit()
        val tag = attributes(name)
        closing = chars.need() == '/'
        if (closing) chars.expect('>')
        chars.unlimited()
        rootSeen = true
        open.add(name)
        return XmlEvent.Start(name, tag.values, tag.kept, tag.cut)
    }

    private fun attributes(element: String): Tag {
        val tag = Tag()
        var spaced = chars.space()
        while (chars.peek() != '>'.code && chars.peek() != '/'.code) {
            if (!spaced) throw XmlBroken()
            attribute(element, tag)
            spaced = chars.space()
        }
        return tag
    }

    private class Tag {
        val values = HashMap<String, XmlValue>()
        val names = HashSet<String>()
        var kept = 0
        var cut = false
    }

    private fun attribute(
        element: String,
        tag: Tag,
    ) {
        if (tag.names.size >= limits.attributes) throw XmlOverLimit()
        val name = chars.name(limits.nameChars)
        // XML forbids it, and the second of two contents must not take away the first.
        if (!tag.names.add(name)) throw XmlBroken()
        chars.space()
        chars.expect('=')
        chars.space()
        val sink = sinkFor(element, name)
        if (sink != null) {
            if (chars.uncounted { chars.value(sink::add) }) sink.tooLong()
            return
        }
        val text = StringBuilder()
        var plain = true
        chars.value { char, asWritten ->
            plain = plain && asWritten
            if (tag.kept < limits.keptChars) {
                text.append(char)
                tag.kept++
            } else {
                tag.cut = true
            }
        }
        tag.values[name] = XmlValue(text.toString(), plain)
    }
}
