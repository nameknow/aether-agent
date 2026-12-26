package com.aether.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkingMemoryTest {

    @Test
    fun `detects stuck loop after three identical screen hashes`() {
        var memory = WorkingMemory(goal = "Find top manga")
        memory = memory.recordScreen("hash-a").recordScreen("hash-a")
        assertFalse(memory.isStuckInLoop())

        memory = memory.recordScreen("hash-a")
        assertTrue(memory.isStuckInLoop())
        assertEquals(3, memory.stepCount)
    }

    @Test
    fun `deduplicates findings and blacklists failed actions`() {
        val memory = WorkingMemory(goal = "Find top manga")
            .recordFinding("One Piece - 9.2")
            .recordFinding("One Piece - 9.2")
            .blacklistAction("tap:540,1200")

        assertEquals(1, memory.verifiedFindings.size)
        assertTrue(memory.isActionBlacklisted("tap:540,1200"))
        assertFalse(memory.isActionBlacklisted("tap:100,200"))
    }
}
