package com.nuvio.tv.livetv.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.tv.livetv.model.LiveChannel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GuideGroupPagesDeviceTest {
    @Test fun pagesMatchVisibleOrderAndInvalidateOnReplacement() {
        val groups = GuideGroupPages()
        val rows = List(50001) { i ->
            val group = if (i / 500 % 2 == 0) "A" else "B"
            LiveChannel(i.toString(), "local", "local", "test", null, null, null,
                group, group, i, url = "https://fixture.invalid/")
        }
        try {
            assertNull(groups.members("A", rows))
            assertEquals(rows.filter { it.groupId == "B" }, groups.members("B", rows))
            assertEquals(rows.filter { it.groupId == "A" }, groups.members("A", rows))
            val changed = rows.drop(1)
            assertNull(groups.members("A", changed))
            assertEquals(changed.filter { it.groupId == "B" }, groups.members("B", changed))
        } finally { groups.close() }
    }
}
