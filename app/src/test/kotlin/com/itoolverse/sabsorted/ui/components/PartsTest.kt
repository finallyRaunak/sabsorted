package com.itoolverse.sabsorted.ui.components

import com.itoolverse.sabsorted.ui.brand.BrandLogo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

private const val NAME = "Tara Mobile"

/** What screens hand to the components: compared by what it holds, and never printed. */
class PartsTest {
    private val event: () -> Unit = {}

    private fun parts(): List<Any> =
        listOf(
            BarItem(1, NAME, "test"),
            SheetTile(1, NAME, "test"),
            SimOption(1, NAME, "test"),
            MenuEntry(1, NAME, "test", event),
            EmptyAction(1, NAME, "test", event),
            AvatarLook.Person(NAME),
            AvatarLook.Business(NAME, BrandLogo(1)),
        )

    @Test
    fun `two with the same in them are equal`() {
        parts().zip(parts()).forEach { (one, other) ->
            assertEquals(one.javaClass.simpleName, one, other)
            assertEquals(one.hashCode(), other.hashCode())
        }
        assertNotEquals(BarItem(1, NAME, "test"), BarItem(2, NAME, "test"))
        assertNotEquals(BarItem(1, NAME, "test"), BarItem(1, "Other", "test"))
        assertNotEquals(BarItem(1, NAME, "test"), BarItem(1, NAME, "other"))
    }

    @Test
    fun `none of them prints what it holds`() {
        parts().forEach { assertFalse(it.javaClass.simpleName, NAME in it.toString()) }
    }
}
