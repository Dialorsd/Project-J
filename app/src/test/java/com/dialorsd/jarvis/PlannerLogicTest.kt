package com.dialorsd.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PlannerLogicTest {
    @Test fun findFreeSlotsMergesOverlapsAndFiltersShortGaps() {
        val busy = listOf(
            9 * 60 to 10 * 60 + 30,
            10 * 60 to 11 * 60,        // overlaps previous
            11 * 60 + 15 to 12 * 60,   // only 15m gap (< 30m)
            15 * 60 to 17 * 60,
        )
        val slots = PlannerLogic.findFreeSlots(busy, dayStartMin = 7 * 60, dayEndMin = 21 * 60, minDurationMin = 30)
        assertEquals(3, slots.size)
        assertEquals(TimeSlot(7 * 60, 9 * 60), slots[0])
        assertEquals(TimeSlot(12 * 60, 15 * 60), slots[1])
        assertEquals(TimeSlot(17 * 60, 21 * 60), slots[2])
    }

    @Test fun parseAndFormatMinutes() {
        assertEquals(9 * 60 + 30, PlannerLogic.parseHHMM("09:30"))
        assertEquals(20 * 60 + 5, PlannerLogic.parseHHMM("20.05"))
        assertEquals("09:30", PlannerLogic.fmtMin(9 * 60 + 30))
    }

    @Test fun weeklyStatsComputesCompletionStreakAndPatterns() {
        val today = LocalDate.of(2026, 12, 6)
        val blocks = listOf(
            PlanBlock(1, today.minusDays(2).toString(), 9 * 60, 10 * 60, "Gym", PlanCategory.TRAINING, status = BlockStatus.DONE),
            PlanBlock(2, today.minusDays(1).toString(), 9 * 60, 10 * 60, "Gym", PlanCategory.TRAINING, status = BlockStatus.DONE),
            PlanBlock(3, today.toString(), 9 * 60, 10 * 60, "Gym", PlanCategory.TRAINING, status = BlockStatus.DONE),
            PlanBlock(4, today.minusDays(1).toString(), 19 * 60, 20 * 60, "Study Kotlin", PlanCategory.STUDY, status = BlockStatus.SKIPPED),
            PlanBlock(5, today.toString(), 19 * 60, 20 * 60, "Study Kotlin", PlanCategory.STUDY, status = BlockStatus.SKIPPED),
        )
        val stats = PlannerLogic.computeWeeklyStats(blocks, emptyList(), today)
        assertEquals(5, stats.totalBlocks)
        assertEquals(3, stats.doneBlocks)
        assertEquals(2, stats.skippedBlocks)
        assertEquals(60, stats.completionPct)
        assertEquals(3, stats.streakDays)
        assertEquals(180, stats.totalDoneMinutes)
        assertTrue(stats.patterns.any { it.contains("evening", ignoreCase = true) })
        assertTrue(stats.patterns.any { it.contains("100% consistency on training", ignoreCase = true) })
    }
}
