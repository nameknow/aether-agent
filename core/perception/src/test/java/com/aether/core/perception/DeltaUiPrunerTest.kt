package com.aether.core.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeltaUiPrunerTest {

    @Test
    fun `filters zero-area nodes, ads, and duplicates`() {
        val raw = listOf(
            UiElement(id = 0, text = "", bounds = UiBounds(0, 0, 0, 0)),
            UiElement(id = 1, text = "Sponsored AdChoices", clickable = true, bounds = UiBounds(0, 0, 400, 100)),
            UiElement(id = 2, text = "One Piece", clickable = true, bounds = UiBounds(20, 200, 500, 320)),
            UiElement(id = 3, text = "One Piece", clickable = true, bounds = UiBounds(22, 202, 500, 320)),
            UiElement(id = 4, text = "Popüler", clickable = true, bounds = UiBounds(20, 340, 300, 420))
        )

        val pruned = DeltaUiPruner.prune(
            packageName = "com.android.chrome",
            activityName = "ChromeTabbedActivity",
            rawElements = raw
        )

        assertEquals(2, pruned.snapshot.elements.size)
        assertFalse(pruned.compactPrompt.contains("Sponsored"))
        assertTrue(pruned.compactPrompt.contains("[1] One Piece"))
        assertTrue(pruned.compactPrompt.contains("[2] Popüler"))
    }

    @Test
    fun `detects screen changes and no-change delta accurately`() {
        val screen1 = listOf(
            UiElement(id = 1, text = "Wi-Fi", clickable = true, bounds = UiBounds(0, 100, 500, 200))
        )
        val screen2 = listOf(
            UiElement(id = 1, text = "Wi-Fi", clickable = true, bounds = UiBounds(0, 100, 500, 200)),
            UiElement(id = 2, text = "Bağlı", clickable = false, bounds = UiBounds(0, 220, 500, 300))
        )

        val first = DeltaUiPruner.prune("com.android.settings", "", screen1)
        val same = DeltaUiPruner.prune("com.android.settings", "", screen1, previous = first.snapshot)
        val changed = DeltaUiPruner.prune("com.android.settings", "", screen2, previous = first.snapshot)

        assertEquals("NO_CHANGE", same.deltaSummary)
        assertNotEquals(first.snapshot.screenHash, changed.snapshot.screenHash)
        assertTrue(changed.deltaSummary.contains("Bağlı"))
    }
}
