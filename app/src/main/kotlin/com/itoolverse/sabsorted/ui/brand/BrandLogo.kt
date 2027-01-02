package com.itoolverse.sabsorted.ui.brand

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.MessageType
import java.time.Instant
import java.time.ZoneOffset

@Immutable
class BrandLogo(
    @DrawableRes val drawable: Int,
)

/** By brand id. Empty until a logo has its source and terms recorded (docs/adding-a-brand.md). */
val BUNDLED_LOGOS: Map<String, BrandLogo> = emptyMap()

private val sorter = MessageSorter()

/** The parser's brand for a sender. It depends on the sender alone, so no message text is given. */
fun brandIdOf(sender: String?): String? {
    val details = sorter.sort(IncomingMessage(sender, "", Instant.EPOCH, ZoneOffset.UTC)).sender
    // Stricter than the brand name: a header without an ending gets no logo.
    return details.brandId?.takeIf { details.type != MessageType.NONE }
}

fun brandLogo(
    sender: String?,
    logos: Map<String, BrandLogo> = BUNDLED_LOGOS,
): BrandLogo? = if (logos.isEmpty()) null else brandIdOf(sender)?.let(logos::get)
