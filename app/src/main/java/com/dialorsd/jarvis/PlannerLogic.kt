package com.dialorsd.jarvis

import java.time.LocalDate

/*
 * Pure Kotlin (no Android imports) planner & progress logic so it is unit-tested on the JVM
 * (app/src/test/.../PlannerLogicTest.kt).
 */

object PlanCategory {
    const val TRAINING = "training"
    const val STUDY = "study"
    const val MEETING = "meeting"
    const val HABIT = "habit"
    const val OTHER = "other"

    fun normalize(raw: String): String {
        val r = raw.trim().lowercase()
        return when {
            r.contains("train") || r.contains("gym") || r.contains("workout") || r.contains("трен") -> TRAINING
            r.contains("stud") || r.contains("learn") || r.contains("read") || r.contains("навч") -> STUDY
            r.contains("meet") || r.contains("call") || r.contains("зустр") -> MEETING
            r.contains("habit") || r.contains("звич") -> HABIT
            else -> OTHER
        }
    }
}

object BlockStatus {
    const val PENDING = "PENDING"
    const val DONE = "DONE"
    const val PARTIAL = "PARTIAL"
    const val SKIPPED = "SKIPPED"

    fun normalize(raw: String): String = when (raw.trim().uppercase()) {
        DONE, "COMPLETE", "COMPLETED", "FINISHED", "ВИКОНАНО" -> DONE
        PARTIAL, "HALF", "ЧАСТКОВО" -> PARTIAL
        SKIPPED, "SKIP", "MISSED", "ПРОПУЩЕНО" -> SKIPPED
        else -> PENDING
    }
}

data class Goal(
    val id: Long,
    val title: String,
    val category: String,
    val targetPerWeek: Int,
    val durationMin: Int,
    val preferredWindow: String = "any", // morning | afternoon | evening | any
    val active: Boolean = true,
)

data class PlanBlock(
    val id: Long,
    val date: String, // YYYY-MM-DD
    val startMin: Int, // minutes after midnight
    val endMin: Int,
    val title: String,
    val category: String,
    val goalId: Long = 0L,
    val status: String = BlockStatus.PENDING,
    val notes: String = "",
    val calendarSynced: Boolean = false,
) {
    val durationMin: Int get() = (endMin - startMin).coerceAtLeast(0)
}

data class ProgressLog(
    val id: Long,
    val blockId: Long,
    val goalId: Long,
    val date: String,
    val category: String,
    val status: String,
    val actualMin: Int,
    val metric: String,
    val createdAt: Long,
)

data class BrainDump(
    val id: Long,
    val tag: String,
    val text: String,
    val createdAt: Long,
)

data class TimeSlot(val startMin: Int, val endMin: Int) {
    val durationMin: Int get() = (endMin - startMin).coerceAtLeast(0)
    fun format(): String = "${PlannerLogic.fmtMin(startMin)}-${PlannerLogic.fmtMin(endMin)} (${durationMin}m)"
}

data class CategoryStat(
    val category: String,
    val totalBlocks: Int,
    val doneBlocks: Int,
    val doneMinutes: Int,
)

data class WeeklyStats(
    val fromDate: String,
    val toDate: String,
    val totalBlocks: Int,
    val doneBlocks: Int,
    val partialBlocks: Int,
    val skippedBlocks: Int,
    val completionPct: Int,
    val streakDays: Int,
    val totalDoneMinutes: Int,
    val byCategory: List<CategoryStat>,
    val patterns: List<String>,
)

object PlannerLogic {
    fun fmtMin(minutes: Int): String {
        val m = minutes.coerceIn(0, 24 * 60)
        return "%02d:%02d".format(m / 60, m % 60)
    }

    fun parseHHMM(s: String): Int? {
        val m = Regex("""(\d{1,2})[:.](\d{2})""").find(s.trim()) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val mi = m.groupValues[2].toIntOrNull() ?: return null
        return if (h in 0..23 && mi in 0..59) h * 60 + mi else null
    }

    /**
     * Finds free windows inside [dayStartMin, dayEndMin] given a list of busy (startMin, endMin) intervals.
     * Merges overlapping busy intervals and filters out gaps shorter than [minDurationMin].
     */
    fun findFreeSlots(
        busy: List<Pair<Int, Int>>,
        dayStartMin: Int = 7 * 60,
        dayEndMin: Int = 22 * 60,
        minDurationMin: Int = 30,
    ): List<TimeSlot> {
        if (dayEndMin <= dayStartMin) return emptyList()
        val clipped = busy
            .map { (s, e) -> s.coerceIn(dayStartMin, dayEndMin) to e.coerceIn(dayStartMin, dayEndMin) }
            .filter { it.second > it.first }
            .sortedBy { it.first }
        val merged = mutableListOf<Pair<Int, Int>>()
        for (iv in clipped) {
            if (merged.isEmpty() || iv.first > merged.last().second) {
                merged += iv
            } else {
                val last = merged.removeAt(merged.lastIndex)
                merged += last.first to maxOf(last.second, iv.second)
            }
        }
        val free = mutableListOf<TimeSlot>()
        var cursor = dayStartMin
        for ((s, e) in merged) {
            if (s - cursor >= minDurationMin) free += TimeSlot(cursor, s)
            cursor = maxOf(cursor, e)
        }
        if (dayEndMin - cursor >= minDurationMin) free += TimeSlot(cursor, dayEndMin)
        return free
    }

    /**
     * Computes 7-day progress stats, active streak (consecutive days ending today or yesterday with >=1 DONE/PARTIAL),
     * per-category totals, and concrete coaching patterns (e.g. skipped evening study blocks).
     */
    fun computeWeeklyStats(blocks: List<PlanBlock>, logs: List<ProgressLog>, today: LocalDate): WeeklyStats {
        val from = today.minusDays(6)
        val fromStr = from.toString()
        val toStr = today.toString()
        val weekBlocks = blocks.filter { it.date in fromStr..toStr }
        val total = weekBlocks.size
        val done = weekBlocks.count { it.status == BlockStatus.DONE }
        val partial = weekBlocks.count { it.status == BlockStatus.PARTIAL }
        val skipped = weekBlocks.count { it.status == BlockStatus.SKIPPED }
        val pct = if (total == 0) 0 else ((done + partial * 0.5) * 100.0 / total).toInt().coerceIn(0, 100)

        val logMinutesByBlock = logs.groupBy { it.blockId }.mapValues { (_, v) -> v.maxOf { it.actualMin } }
        fun doneMins(b: PlanBlock): Int = when (b.status) {
            BlockStatus.DONE -> logMinutesByBlock[b.id]?.takeIf { it > 0 } ?: b.durationMin
            BlockStatus.PARTIAL -> logMinutesByBlock[b.id]?.takeIf { it > 0 } ?: (b.durationMin / 2)
            else -> 0
        }

        val totalDoneMin = weekBlocks.sumOf { doneMins(it) }
        val byCat = weekBlocks.groupBy { it.category }.entries.sortedBy { it.key }.map { (cat, list) ->
            CategoryStat(
                category = cat,
                totalBlocks = list.size,
                doneBlocks = list.count { it.status == BlockStatus.DONE },
                doneMinutes = list.sumOf { doneMins(it) },
            )
        }

        // Streak: consecutive days with at least one DONE or PARTIAL block/log.
        val activeDays = (blocks.filter { it.status == BlockStatus.DONE || it.status == BlockStatus.PARTIAL }.map { it.date } +
            logs.filter { it.status == BlockStatus.DONE || it.status == BlockStatus.PARTIAL }.map { it.date }).toSet()
        var streak = 0
        var d = if (today.toString() in activeDays) today else today.minusDays(1)
        while (d.toString() in activeDays) {
            streak++
            d = d.minusDays(1)
        }

        // Pattern detection for Weekly Coaching
        val patterns = mutableListOf<String>()
        val skippedEvening = weekBlocks.filter { it.status == BlockStatus.SKIPPED && it.startMin >= 17 * 60 }
        if (skippedEvening.size >= 2) {
            val topCat = skippedEvening.groupingBy { it.category }.eachCount().maxByOrNull { it.value }?.key ?: "tasks"
            patterns += "Skipped ${skippedEvening.size} evening blocks (mostly $topCat after 17:00) — consider moving them earlier."
        }
        val skippedMorning = weekBlocks.filter { it.status == BlockStatus.SKIPPED && it.startMin < 11 * 60 }
        if (skippedMorning.size >= 2) {
            patterns += "Skipped ${skippedMorning.size} morning blocks (before 11:00) — afternoon slots may stick better."
        }
        for (cs in byCat) {
            if (cs.totalBlocks >= 3 && cs.doneBlocks == cs.totalBlocks) {
                patterns += "100% consistency on ${cs.category} (${cs.doneBlocks}/${cs.totalBlocks} sessions, ${cs.doneMinutes} min)."
            }
        }
        if (streak >= 3) patterns += "Active $streak-day streak."

        return WeeklyStats(
            fromDate = fromStr,
            toDate = toStr,
            totalBlocks = total,
            doneBlocks = done,
            partialBlocks = partial,
            skippedBlocks = skipped,
            completionPct = pct,
            streakDays = streak,
            totalDoneMinutes = totalDoneMin,
            byCategory = byCat,
            patterns = patterns,
        )
    }
}
