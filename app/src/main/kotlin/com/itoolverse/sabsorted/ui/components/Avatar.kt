@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.brand.BrandLogo
import com.itoolverse.sabsorted.ui.brand.initialOf
import com.itoolverse.sabsorted.ui.brand.senderColourIndex
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.tones

private const val INITIAL_MAX_SCALE = 1.3f
private const val HASH_FACTOR = 31

/** Who a row or a chat is from, as a picture. */
@Immutable
sealed interface AvatarLook {
    // Equal by hand: a list compares them to skip rows, and a data class would print the name.
    class Person(
        val name: String,
    ) : AvatarLook {
        override fun equals(other: Any?) = other is Person && other.name == name

        override fun hashCode() = name.hashCode()
    }

    /**
     * [name] gives the initial and the colour: the brand's name, or the sender code without its operator, so that
     * one sender looks the same whichever network carried the message.
     */
    class Business(
        val name: String,
        val logo: BrandLogo? = null,
    ) : AvatarLook {
        override fun equals(other: Any?) =
            other is Business && other.name == name && other.logo?.drawable == logo?.drawable

        override fun hashCode() = HASH_FACTOR * name.hashCode() + (logo?.drawable ?: 0)
    }

    data object PlainNumber : AvatarLook

    data object Warning : AvatarLook
}

/** Not spoken: the name beside it is. */
@Composable
fun Avatar(
    look: AvatarLook,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val sized = modifier.size(Size.avatar).clearAndSetSemantics {}
    val colours = MaterialTheme.colorScheme
    when {
        selected -> {
            Box(sized.background(colours.primary, CircleShape), Alignment.Center) {
                Symbol(R.drawable.ic_check, colours.onPrimary)
            }
        }

        look is AvatarLook.Business -> {
            BusinessAvatar(look, sized)
        }

        look is AvatarLook.Warning -> {
            WarningAvatar(sized)
        }

        else -> {
            Box(sized.background(colours.primaryContainer, CircleShape), Alignment.Center) {
                Initial((look as? AvatarLook.Person)?.name, colours.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun BusinessAvatar(
    look: AvatarLook.Business,
    modifier: Modifier,
) {
    val tones = MaterialTheme.tones
    val shaped = modifier.clip(MaterialTheme.shapes.medium)
    if (look.logo != null) {
        Image(painterResource(look.logo.drawable), contentDescription = null, shaped.fillMaxSize())
    } else {
        Box(shaped.background(tones.senders[senderColourIndex(look.name)]), Alignment.Center) {
            Initial(look.name, tones.onSender)
        }
    }
}

@Composable
private fun WarningAvatar(modifier: Modifier) {
    val colour = MaterialTheme.colorScheme.error
    Box(
        modifier.drawBehind {
            val width = Size.stroke.toPx()
            // Dashes and gaps twice as long as the line is thick.
            val dash = PathEffect.dashPathEffect(floatArrayOf(width * 2, width * 2))
            drawCircle(colour, radius = (size.minDimension - width) / 2, style = Stroke(width, pathEffect = dash))
        },
        Alignment.Center,
    ) {
        Symbol(R.drawable.ic_triangle_alert, colour)
    }
}

// The person icon where there is no name, or no letter in it.
@Composable
private fun Initial(
    name: String?,
    colour: Color,
) {
    val initial = name?.let(::initialOf)
    if (initial == null) {
        Symbol(R.drawable.ic_user, colour)
    } else {
        // The shape does not grow with the text size, so the letter stops before it reaches the edge.
        val density = LocalDensity.current
        val capped = Density(density.density, minOf(density.fontScale, INITIAL_MAX_SCALE))
        CompositionLocalProvider(LocalDensity provides capped) {
            Text(text = initial, color = colour, style = MaterialTheme.typography.titleLarge, maxLines = 1)
        }
    }
}

@Composable
private fun Symbol(
    icon: Int,
    colour: Color,
) = Icon(painterResource(icon), contentDescription = null, Modifier.size(Size.icon), colour)
