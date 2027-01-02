package com.itoolverse.sabsorted.ui.brand

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable

@Immutable
class BrandLogo(
    @DrawableRes val drawable: Int,
)

/** By brand id. Empty until a logo has its source and terms recorded (docs/adding-a-brand.md). */
val BUNDLED_LOGOS: Map<String, BrandLogo> = emptyMap()

// The id must come from the parser's result for the whole sender, never from a name or a text.
fun brandLogo(
    brandId: String?,
    logos: Map<String, BrandLogo> = BUNDLED_LOGOS,
): BrandLogo? = brandId?.let(logos::get)
