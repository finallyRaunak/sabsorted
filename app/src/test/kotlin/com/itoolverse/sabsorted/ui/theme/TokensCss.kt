package com.itoolverse.sabsorted.ui.theme

import androidx.compose.ui.graphics.Color
import java.io.File
import kotlin.math.roundToInt

private const val PATH = "design/tokens/tokens.css"

/** A file by its path from the repository's root, which is above the directory the tests run in. */
internal fun repositoryFile(path: String): File =
    generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, path) }
        .first { it.isFile }

/** design/tokens/tokens.css, read the way a browser applies it to the page or to one colour picker dot. */
internal class TokensCss private constructor(
    private val rules: List<Rule>,
) {
    private class Rule(
        val attributes: Map<String, String>,
        val values: Map<String, String>,
    )

    /** The names that were asked for, to find a token that nothing checks. */
    val read = mutableSetOf<String>()

    val declared: Set<String> = rules.flatMapTo(mutableSetOf()) { it.values.keys }

    fun value(
        name: String,
        colour: String = "blue",
        mode: String = "light",
        black: Boolean = false,
    ): String {
        val element = mutableMapOf("color" to colour, "mode" to mode)
        if (black) element["black"] = ""
        return find(name, element) { "swatch" !in it }
    }

    fun swatch(
        name: String,
        colour: String,
        mode: String,
    ): Color = parseColour(find(name, mapOf("swatch" to colour, "mode" to mode)) { "swatch" in it })

    fun colour(
        name: String,
        colour: String = "blue",
        mode: String = "light",
        black: Boolean = false,
    ): Color = parseColour(value(name, colour, mode, black))

    /** The first number of the value: `2px`, `180ms`, `600`, `calc(28px * ...)`. */
    fun number(name: String): Float = requireNotNull(NUMBER.find(value(name))) { "$name has no number" }.value.toFloat()

    fun numbers(name: String): List<Float> = NUMBER.findAll(value(name)).map { it.value.toFloat() }.toList()

    // A selector with more attributes wins; between equals, the later rule does.
    private fun find(
        name: String,
        element: Map<String, String>,
        wanted: (Map<String, String>) -> Boolean,
    ): String {
        read += name
        val rule =
            rules
                .filter { name in it.values && wanted(it.attributes) }
                .filter { rule -> rule.attributes.all { element[it.key] == it.value } }
                .sortedBy { maxOf(it.attributes.size, 1) }
                .lastOrNull()
        return requireNotNull(rule) { "$name is not in $PATH for $element" }.values.getValue(name)
    }

    private fun parseColour(text: String): Color {
        if (text.startsWith("#")) return Color(0xFF000000 or text.drop(1).toLong(radix = 16))
        val parts = NUMBER.findAll(text).map { it.value.toFloat() }.toList()
        val (red, green, blue) = parts.map { it.roundToInt() }
        return Color(red, green, blue, (parts[3] * 255).roundToInt())
    }

    companion object {
        private val NUMBER = Regex("""\d*\.?\d+""")
        private val COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
        private val AT_RULE = Regex("""@font-face\s*\{[^}]*}|@media[^{]*\{(?:[^{}]*\{[^}]*})*\s*}""")
        private val BLOCK = Regex("""([^{}]+)\{([^{}]*)}""")
        private val ATTRIBUTE = Regex("""\[data-(\w+)(?:="(\w+)")?]""")
        private val DECLARATION = Regex("""(--[\w-]+)\s*:\s*([^;]+);""")

        fun load(): TokensCss {
            val text = repositoryFile(PATH).readText().replace(COMMENT, "").replace(AT_RULE, "")
            val rules =
                BLOCK.findAll(text).flatMap { block ->
                    val values =
                        DECLARATION
                            .findAll(block.groupValues[2])
                            .associate { it.groupValues[1] to it.groupValues[2].trim() }
                    block.groupValues[1].split(',').map { selector ->
                        val attributes =
                            ATTRIBUTE
                                .findAll(
                                    selector,
                                ).associate { it.groupValues[1] to it.groupValues[2] }
                        require(attributes.isNotEmpty() || selector.trim() == ":root") { "Unknown selector $selector" }
                        Rule(attributes, values)
                    }
                }
            return TokensCss(rules.toList())
        }
    }
}
