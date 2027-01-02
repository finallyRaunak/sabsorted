@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.Tone
import com.itoolverse.sabsorted.ui.theme.Tones
import com.itoolverse.sabsorted.ui.theme.tones

/** What a tag is about: its icon and colours. The words come from the caller. */
enum class TagKind(
    @DrawableRes internal val icon: Int,
    internal val tone: (Tones) -> Tone,
) {
    DEBIT(R.drawable.ic_arrow_up_right, Tones::out),
    CREDIT(R.drawable.ic_arrow_down_left, Tones::credit),
    REFUND(R.drawable.ic_undo_2, Tones::credit),
    DUE(R.drawable.ic_calendar_clock, Tones::due),
    DELIVERY(R.drawable.ic_truck, Tones::order),
    DELIVERY_PAST(R.drawable.ic_truck, Tones::neutral),
    DELIVERED(R.drawable.ic_package_check, Tones::credit),
    CODE(R.drawable.ic_key_round, Tones::code),
    CODE_EXPIRED(R.drawable.ic_clock, Tones::neutral),
    OFFER(R.drawable.ic_tag, Tones::neutral),
    GOVERNMENT(R.drawable.ic_landmark, Tones::neutral),
    SIM(R.drawable.ic_card_sim, Tones::neutral),
    WARNING(R.drawable.ic_triangle_alert, Tones::warn),
}

/** An icon and words, never colour alone. Not a button. */
@Composable
fun Tag(
    kind: TagKind,
    text: String,
    modifier: Modifier = Modifier,
) {
    val tone = kind.tone(MaterialTheme.tones)
    val style = MaterialTheme.typography.bodySmall
    // Where large text leaves too little room, it shrinks as far as its normal size before any of it is cut.
    val density = LocalDensity.current
    val drawnAtNormal = style.fontSize.value.dp
    val normalSize = with(density) { drawnAtNormal.toSp() }
    val shown = remember(text) { oneLine(text) }
    Row(
        modifier =
            modifier
                .background(tone.fill, MaterialTheme.shapes.small)
                .padding(horizontal = Space.s2, vertical = Space.s0),
        horizontalArrangement = Arrangement.spacedBy(Space.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(kind.icon), contentDescription = null, Modifier.size(Size.iconSmall), tone.ink)
        Text(
            text = shown,
            color = tone.ink,
            style = style,
            autoSize = TextAutoSize.StepBased(minFontSize = normalSize, maxFontSize = style.fontSize),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
