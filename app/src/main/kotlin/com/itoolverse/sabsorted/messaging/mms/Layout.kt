// The layout that comes first in a picture message, as Android's own Messaging app writes it, so that an older
// phone shows the parts together and in order. It names each part by its location.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.OutgoingPart
import com.itoolverse.sabsorted.messaging.mms.pdu.SMIL_TYPE

private const val NAME = "smil.xml"
private const val TEXT_REGION = "Text"
private const val PICTURE_REGION = "Image"
private const val SHOWN_MS = 5_000

/** [parts] with their layout in front. Their names are plain ASCII, so none needs escaping. */
internal fun withLayout(parts: List<OutgoingPart>): List<OutgoingPart> =
    listOf(OutgoingPart(SMIL_TYPE, NAME, layoutOf(parts).toByteArray())) + parts

private fun layoutOf(parts: List<OutgoingPart>): String {
    val (texts, files) = parts.partition { it.contentType == "text/plain" }
    val isVisual = files.any { it.contentType.startsWith("image/") || it.contentType.startsWith("video/") }
    val regions =
        when {
            isVisual && texts.isNotEmpty() -> picture("80%") + region(TEXT_REGION, "80%", "20%")
            isVisual -> picture("100%")
            texts.isNotEmpty() -> region(TEXT_REGION, "0", "100%")
            else -> ""
        }
    val body = (files + texts).joinToString("") { shown(it) }
    return "<smil><head><layout><root-layout/>$regions</layout></head><body>$body</body></smil>"
}

private fun picture(height: String) =
    "<region id=\"$PICTURE_REGION\" fit=\"meet\" top=\"0\" left=\"0\" height=\"$height\" width=\"100%\"/>"

private fun region(
    id: String,
    top: String,
    height: String,
) = "<region id=\"$id\" top=\"$top\" left=\"0\" height=\"$height\" width=\"100%\"/>"

// A sound or a film plays for as long as it is, so it is given no duration.
private fun shown(part: OutgoingPart): String {
    val src = "src=\"${part.name}\""
    val type = part.contentType
    val timed = "<par dur=\"${SHOWN_MS}ms\">"
    return when {
        type == "text/plain" -> "$timed<text $src region=\"$TEXT_REGION\"/></par>"
        type.startsWith("image/") -> "$timed<img $src region=\"$PICTURE_REGION\"/></par>"
        type.startsWith("video/") -> "<par><video $src region=\"$PICTURE_REGION\"/></par>"
        type.startsWith("audio/") -> "<par><audio $src/></par>"
        else -> "$timed<ref $src/></par>"
    }
}
