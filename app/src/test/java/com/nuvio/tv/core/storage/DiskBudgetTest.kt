package com.nuvio.tv.core.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskBudgetTest {
    private val gb = 1024L * 1024L * 1024L

    @Test
    fun `a tv with little storage gets small caches`() = assertTrue(DiskBudget.isSmall(5 * gb, 3 * gb))

    @Test
    fun `a full device gets small caches too`() = assertTrue(DiskBudget.isSmall(32 * gb, gb / 2))

    @Test
    fun `a roomy box keeps the large ones`() = assertFalse(DiskBudget.isSmall(32 * gb, 12 * gb))

    @Test
    fun `unknown sizes change nothing`() = assertFalse(DiskBudget.isSmall(0, 0))
}
