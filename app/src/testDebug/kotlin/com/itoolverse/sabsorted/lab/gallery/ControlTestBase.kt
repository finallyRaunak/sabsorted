package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import com.itoolverse.sabsorted.ui.theme.Size
import org.robolectric.RuntimeEnvironment

internal fun words(
    id: Int,
    vararg values: Any,
): String = RuntimeEnvironment.getApplication().getString(id, *values)

internal fun SemanticsNodeInteraction.assertRole(role: Role) =
    assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, role))

internal fun SemanticsNodeInteraction.assertTouchSize() =
    assertWidthIsAtLeast(Size.touch).assertHeightIsAtLeast(Size.touch)
