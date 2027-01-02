package com.itoolverse.sabsorted.backup.run

import org.junit.Assert.assertEquals
import org.junit.Test

class StoragePermissionTest {
    @Test
    fun `only Android 8 and 9 need it, for Documents, while it is not given`() {
        for (sdk in 26..37) {
            for (isPicked in listOf(false, true)) {
                for (isAllowed in listOf(false, true)) {
                    val expected = sdk <= 28 && !isPicked && !isAllowed

                    assertEquals(expected, isStoragePermissionNeeded(sdk, isPicked, isAllowed))
                }
            }
        }
    }
}
