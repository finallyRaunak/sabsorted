// Android names a part's file after its location and refuses the part when that file cannot be made.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.user.OperationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MOST_BYTES = 100
private val BYTES = ByteArray(300) { it.toByte() }

class RestorePartNamesTest {
    @get:Rule
    internal val world = RestoreWorld()

    private fun part(
        index: Int,
        name: String?,
    ) = FilePart(index, "image/jpeg", name, null, BYTES.size.toLong())

    private fun comesBack(vararg names: String?) =
        world.run {
            file(
                mms(1, names.mapIndexed(::part)),
                *names.indices.map { chunk(1, it, BYTES) }.toTypedArray(),
            )

            restore()

            assertEquals(OperationState.DONE, state())
            assertEquals(
                List(names.size) { shaOf(BYTES) },
                messages().single().parts.map { it.sha256 },
            )
        }

    @Test
    fun aPictureWithAVeryLongNameComesBack() = comesBack("n".repeat(600) + ".jpg")

    @Test
    fun aPictureWithALongHindiNameComesBack() = comesBack("फ़ोटो".repeat(40) + ".jpg")

    @Test
    fun aNameThatNoFileCanHaveComesBack() = comesBack("a\u0000b.jpg")

    @Test
    fun picturesOfOneNameOrOfNoneComeBack() =
        comesBack("same.jpg", "same.jpg", null, null, "dir/same.jpg", "0-same.jpg")

    @Test
    fun aNameThatFitsIsKept() {
        assertEquals(mapOf(0 to "a.jpg", 1 to "b.jpg"), locationsOf(listOf(part(0, "a.jpg"), part(1, "b.jpg"))))
        // Ours keep their names: a screen tells by them that there is more.
        assertEquals("full-text-0.txt", locationsOf(listOf(part(0, "full-text-0.txt")))[0])
    }

    @Test
    fun aLongNameIsCutWithItsExtensionKept() {
        val cut = locationsOf(listOf(part(0, "न".repeat(300) + ".jpg"))).getValue(0)

        assertTrue(cut.toByteArray().size <= MOST_BYTES && cut.endsWith(".jpg"))
    }
}
