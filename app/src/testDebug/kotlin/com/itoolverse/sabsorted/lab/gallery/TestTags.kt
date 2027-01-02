package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule

/** The test tags on screen that hold any of [texts]: message text must never be in one. */
internal fun ComposeContentTestRule.tagsHolding(vararg texts: String): List<String> {
    val tags =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
    check(tags.isNotEmpty())
    return tags.filter { tag -> texts.any { it in tag } }
}
