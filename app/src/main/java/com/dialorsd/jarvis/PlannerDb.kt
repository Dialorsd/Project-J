package com.dialorsd.jarvis

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.mutableStateListOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure Android SQLiteOpenHelper (zero extra Gradle plugins) backing Jarvis v5 Planner,
 * Progress Tracking, Goals, and Quick Voice Brain-Dumps.
 */
private class PlannerDbHelper(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "jarvis_planner.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE goals (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                category TEXT NOT NULL,
                target_per_week INTEGER NOT NULL,
                duration_min INTEGER NOT NULL,
                preferred_window TEXT NOT NULL DEFAULT 'any',
                active INTEGER NOT NULL DEFAULT 1
            )"""
        )
        db.execSQL(
            """CREATE TABLE plan_blocks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT NOT NULL,
                start_min INTEGER NOT NULL,
                end_min INTEGER NOT NULL,
                title TEXT NOT NULL,
                category TEXT NOT NULL,
                goal_id INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'PENDING',
                notes TEXT NOT NULL DEFAULT '',
                calendar_synced INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL("CREATE INDEX idx_blocks_date ON plan_blocks(date, start_min)")
        db.execSQL(
            """CREATE TABLE progress_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                block_id INTEGER NOT NULL DEFAULT 0,
                goal_id INTEGER NOT NULL DEFAULT 0,
                date TEXT NOT NULL,
                category TEXT NOT NULL,
                status TEXT NOT NULL,
                actual_min INTEGER NOT NULL DEFAULT 0,
                metric TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX idx_logs_date ON progress_logs(date)")
        db.execSQL(
            """CREATE TABLE brain_dumps (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                tag TEXT NOT NULL DEFAULT 'thought',
                text TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}

/** App-wide Planner, Progress, Goals & Brain-Dump repository with Compose-observable snapshots. */
object PlannerStore {
    private var helper: PlannerDbHelper? = null

    val goals = mutableStateListOf<Goal>()
    val blocks = mutableStateListOf<PlanBlock>()      // recent + upcoming window for UI
    val dumps = mutableStateListOf<BrainDump>()

    @Synchronized
    private fun db(ctx: Context): SQLiteDatabase {
        val h = helper ?: PlannerDbHelper(ctx.applicationContext).also { helper = it }
        return h.writableDatabase
    }

    fun init(ctx: Context) {
        db(ctx)
        refresh(ctx)
    }

    @Synchronized
    fun refresh(ctx: Context) {
        val d = db(ctx)
        val today = LocalDate.now()
        val from = today.minusDays(14).toString()
        val to = today.plusDays(14).toString()
        val g = queryGoals(d)
        val b = queryBlocks(d, from, to)
        val bd = queryDumps(d, 50)
        Store.runOnMain {
            goals.clear(); goals.addAll(g)
            blocks.clear(); blocks.addAll(b)
            dumps.clear(); dumps.addAll(bd)
        }
    }

    // ---- Goals ----

    @Synchronized
    fun addGoal(ctx: Context, title: String, category: String, targetPerWeek: Int, durationMin: Int, preferredWindow: String = "any"): Goal {
        val cat = PlanCategory.normalize(category)
        val t = title.trim().take(120).ifBlank { cat.replaceFirstChar { it.uppercase() } }
        val cv = ContentValues().apply {
            put("title", t)
            put("category", cat)
            put("target_per_week", targetPerWeek.coerceIn(1, 21))
            put("duration_min", durationMin.coerceIn(5, 480))
            put("preferred_window", preferredWindow.trim().lowercase().ifBlank { "any" })
            put("active", 1)
        }
        val id = db(ctx).insert("goals", null, cv)
        refresh(ctx)
        return Goal(id, t, cat, targetPerWeek.coerceIn(1, 21), durationMin.coerceIn(5, 480), preferredWindow, true)
    }

    @Synchronized
    fun deleteGoal(ctx: Context, id: Long) {
        db(ctx).delete("goals", "id = ?", arrayOf(id.toString()))
        refresh(ctx)
    }

    // ---- Plan Blocks ----

    @Synchronized
    fun addBlock(
        ctx: Context,
        date: String,
        startMin: Int,
        endMin: Int,
        title: String,
        category: String,
        goalId: Long = 0L,
        notes: String = "",
        syncCalendar: Boolean = false,
        remind: Boolean = false,
    ): PlanBlock {
        val dStr = normalizeDate(date)
        val sMin = startMin.coerceIn(0, 23 * 60 + 55)
        val eMin = endMin.coerceIn(sMin + 5, 24 * 60)
        val cat = PlanCategory.normalize(category)
        val cleanTitle = title.trim().take(140).ifBlank { cat.replaceFirstChar { it.uppercase() } }
        var synced = false
        if (syncCalendar && DeviceCalendar.canWrite(ctx)) {
            runCatching {
                DeviceCalendar.add(ctx, cleanTitle, "${dStr}T${PlannerLogic.fmtMin(sMin)}", "${dStr}T${PlannerLogic.fmtMin(eMin)}", "")
                synced = true
            }
        }
        val cv = ContentValues().apply {
            put("date", dStr)
            put("start_min", sMin)
            put("end_min", eMin)
            put("title", cleanTitle)
            put("category", cat)
            put("goal_id", goalId)
            put("status", BlockStatus.PENDING)
            put("notes", notes.trim().take(300))
            put("calendar_synced", if (synced) 1 else 0)
        }
        val id = db(ctx).insert("plan_blocks", null, cv)
        if (remind) {
            runCatching {
                val at = LocalDate.parse(dStr).atTime(sMin / 60, sMin % 60).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (at > System.currentTimeMillis() + 15_000L) Timers.addAt(ctx, at, cleanTitle)
            }
        }
        EventLog.add(ctx, "plan", "Planned \"$cleanTitle\" on $dStr ${PlannerLogic.fmtMin(sMin)}-${PlannerLogic.fmtMin(eMin)}")
        refresh(ctx)
        return PlanBlock(id, dStr, sMin, eMin, cleanTitle, cat, goalId, BlockStatus.PENDING, notes, synced)
    }

    @Synchronized
    fun moveBlock(ctx: Context, match: String, newDate: String?, newStartMin: Int, newDurationMin: Int? = null): PlanBlock? {
        val q = match.trim().lowercase()
        val today = LocalDate.now().toString()
        val candidates = queryBlocks(db(ctx), today, LocalDate.now().plusDays(14).toString())
        val hit = candidates.firstOrNull { it.status == BlockStatus.PENDING && (it.title.lowercase().contains(q) || it.category.equals(q, true)) }
            ?: candidates.firstOrNull { it.title.lowercase().contains(q) || it.category.equals(q, true) }
            ?: return null
        val dur = (newDurationMin ?: hit.durationMin).coerceIn(10, 480)
        val dStr = if (!newDate.isNullOrBlank()) normalizeDate(newDate) else hit.date
        val sMin = newStartMin.coerceIn(0, 23 * 60 + 50)
        val eMin = (sMin + dur).coerceAtMost(24 * 60)
        val cv = ContentValues().apply {
            put("date", dStr)
            put("start_min", sMin)
            put("end_min", eMin)
        }
        db(ctx).update("plan_blocks", cv, "id = ?", arrayOf(hit.id.toString()))
        refresh(ctx)
        return hit.copy(date = dStr, startMin = sMin, endMin = eMin)
    }

    @Synchronized
    fun setBlockStatus(ctx: Context, blockId: Long, status: String, actualMin: Int = 0, metric: String = ""): PlanBlock? {
        val d = db(ctx)
        val b = queryBlockById(d, blockId) ?: return null
        val st = BlockStatus.normalize(status)
        val cv = ContentValues().apply {
            put("status", st)
            if (metric.isNotBlank()) put("notes", metric.trim().take(300))
        }
        d.update("plan_blocks", cv, "id = ?", arrayOf(blockId.toString()))
        if (st != BlockStatus.PENDING) {
            val mins = if (actualMin > 0) actualMin else if (st == BlockStatus.DONE) b.durationMin else if (st == BlockStatus.PARTIAL) b.durationMin / 2 else 0
            val lcv = ContentValues().apply {
                put("block_id", b.id)
                put("goal_id", b.goalId)
                put("date", b.date)
                put("category", b.category)
                put("status", st)
                put("actual_min", mins)
                put("metric", metric.trim().take(200))
                put("created_at", System.currentTimeMillis())
            }
            d.insert("progress_logs", null, lcv)
            EventLog.add(ctx, "progress", "${b.title}: $st" + (if (metric.isNotBlank()) " ($metric)" else ""))
        }
        refresh(ctx)
        return b.copy(status = st, notes = metric.ifBlank { b.notes })
    }

    @Synchronized
    fun setStatusByMatch(ctx: Context, match: String, status: String, actualMin: Int = 0, metric: String = ""): PlanBlock? {
        val q = match.trim().lowercase()
        val today = LocalDate.now().toString()
        val list = queryBlocks(db(ctx), LocalDate.now().minusDays(1).toString(), LocalDate.now().plusDays(1).toString())
        val hit = list.firstOrNull { it.date == today && it.status == BlockStatus.PENDING && (it.title.lowercase().contains(q) || it.category.equals(q, true)) }
            ?: list.firstOrNull { it.date == today && (it.title.lowercase().contains(q) || it.category.equals(q, true)) }
            ?: list.firstOrNull { it.title.lowercase().contains(q) || it.category.equals(q, true) }
            ?: return null
        return setBlockStatus(ctx, hit.id, status, actualMin, metric)
    }

    fun markMatchingBlockDone(ctx: Context, query: String): PlanBlock? =
        setStatusByMatch(ctx, query, BlockStatus.DONE)

    @Synchronized
    fun deleteBlock(ctx: Context, blockId: Long) {
        db(ctx).delete("plan_blocks", "id = ?", arrayOf(blockId.toString()))
        refresh(ctx)
    }

    // ---- Free Slots (Calendar + PlanBlocks) ----

    fun freeSlotsForDate(ctx: Context, dateStr: String, minDurationMin: Int = 30): List<TimeSlot> {
        val d = runCatching { LocalDate.parse(normalizeDate(dateStr)) }.getOrElse { LocalDate.now() }
        val zone = ZoneId.systemDefault()
        val dayStartMs = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEndMs = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val busy = mutableListOf<Pair<Int, Int>>()

        // 1) Existing Jarvis plan blocks for that date
        synchronized(this) {
            queryBlocks(db(ctx), d.toString(), d.toString())
                .filter { it.status != BlockStatus.SKIPPED }
                .forEach { busy += it.startMin to it.endMin }
        }

        // 2) Device Google Calendar events for that date
        if (DeviceCalendar.canRead(ctx)) {
            DeviceCalendar.instances(ctx, dayStartMs, dayEndMs).filter { !it.allDay }.forEach { ev ->
                val s = Instant.ofEpochMilli(maxOf(ev.begin, dayStartMs)).atZone(zone)
                val e = Instant.ofEpochMilli(minOf(ev.end, dayEndMs)).atZone(zone)
                val sm = s.hour * 60 + s.minute
                val em = if (e.toLocalDate().isAfter(d)) 24 * 60 else e.hour * 60 + e.minute
                if (em > sm) busy += sm to em
            }
        }
        return PlannerLogic.findFreeSlots(busy, dayStartMin = 7 * 60, dayEndMin = 22 * 60, minDurationMin = minDurationMin)
    }

    // ---- Brain Dumps ----

    @Synchronized
    fun addBrainDump(ctx: Context, tag: String, text: String): BrainDump {
        val clean = text.trim().take(500)
        val t = tag.trim().lowercase().ifBlank { "thought" }
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("tag", t)
            put("text", clean)
            put("created_at", now)
        }
        val id = db(ctx).insert("brain_dumps", null, cv)
        EventLog.add(ctx, "dump", "[$t] $clean")
        refresh(ctx)
        return BrainDump(id, t, clean, now)
    }

    @Synchronized
    fun deleteBrainDump(ctx: Context, id: Long) {
        db(ctx).delete("brain_dumps", "id = ?", arrayOf(id.toString()))
        refresh(ctx)
    }

    // ---- Stats & Compact Prompts (Token-Optimized) ----

    @Synchronized
    fun weeklyStats(ctx: Context, today: LocalDate = LocalDate.now()): WeeklyStats {
        val d = db(ctx)
        // Load 30 days back so streak calculation is accurate beyond 7 days.
        val allBlocks = queryBlocks(d, today.minusDays(30).toString(), today.toString())
        val allLogs = queryLogs(d, today.minusDays(30).toString(), today.toString())
        return PlannerLogic.computeWeeklyStats(allBlocks, allLogs, today)
    }

    /** Ultra-compact 3-5 line summary injected into chat/Live prompts to keep token usage tiny. */
    @Synchronized
    fun compactPromptSummary(ctx: Context): String {
        val d = db(ctx)
        val today = LocalDate.now().toString()
        val todayList = queryBlocks(d, today, today)
        val stats = weeklyStats(ctx)
        val sb = StringBuilder()
        if (todayList.isNotEmpty()) {
            sb.append("Today's plan: ")
            sb.append(todayList.joinToString("; ") {
                "${PlannerLogic.fmtMin(it.startMin)} ${it.title} [${it.category}:${it.status}]"
            })
        } else {
            sb.append("Today's plan: none.")
        }
        if (stats.totalBlocks > 0 || stats.streakDays > 0) {
            sb.append("\n7-day progress: ${stats.doneBlocks}/${stats.totalBlocks} (${stats.completionPct}%), streak ${stats.streakDays}d")
            if (stats.byCategory.isNotEmpty()) {
                sb.append(" | ").append(stats.byCategory.joinToString(", ") { "${it.category} ${it.doneBlocks}/${it.totalBlocks} (${it.doneMinutes}m)" })
            }
        }
        val activeGoals = queryGoals(d).filter { it.active }
        if (activeGoals.isNotEmpty()) {
            sb.append("\nGoals: ").append(activeGoals.take(5).joinToString("; ") { "${it.title} (${it.targetPerWeek}x/wk, ${it.durationMin}m)" })
        }
        return sb.toString()
    }

    /** Detailed 7-day report for Progress tool & Sunday Weekly Coaching. */
    @Synchronized
    fun weeklyFacts(ctx: Context): String {
        val d = db(ctx)
        val stats = weeklyStats(ctx)
        val activeGoals = queryGoals(d).filter { it.active }
        val recentDumps = queryDumps(d, 10)
        val sb = StringBuilder()
        sb.append("Period: ${stats.fromDate} to ${stats.toDate}\n")
        sb.append("Completed: ${stats.doneBlocks}/${stats.totalBlocks} blocks (${stats.completionPct}%), partial: ${stats.partialBlocks}, skipped: ${stats.skippedBlocks}, total logged time: ${stats.totalDoneMinutes} min.\n")
        sb.append("Current streak: ${stats.streakDays} day(s).\n")
        if (stats.byCategory.isNotEmpty()) {
            sb.append("By category:\n")
            stats.byCategory.forEach { cs ->
                sb.append("- ${cs.category}: ${cs.doneBlocks}/${cs.totalBlocks} done (${cs.doneMinutes} min)\n")
            }
        }
        if (activeGoals.isNotEmpty()) {
            sb.append("Active goals: ").append(activeGoals.joinToString("; ") { "${it.title} (${it.targetPerWeek}x/wk)" }).append('\n')
        }
        if (stats.patterns.isNotEmpty()) {
            sb.append("Detected patterns:\n")
            stats.patterns.forEach { sb.append("- $it\n") }
        }
        if (recentDumps.isNotEmpty()) {
            sb.append("Recent brain-dumps:\n")
            recentDumps.take(5).forEach { sb.append("- [${it.tag}] ${it.text}\n") }
        }
        return sb.toString().trimEnd()
    }

    fun normalizeDate(raw: String): String {
        val t = raw.trim().lowercase()
        return when {
            t.isBlank() || t == "today" || t == "сьогодні" -> LocalDate.now().toString()
            t == "tomorrow" || t == "завтра" -> LocalDate.now().plusDays(1).toString()
            else -> runCatching { LocalDate.parse(t.take(10)).toString() }.getOrElse { LocalDate.now().toString() }
        }
    }

    // ---- SQLite queries ----

    private fun queryGoals(db: SQLiteDatabase): List<Goal> {
        val out = mutableListOf<Goal>()
        db.rawQuery("SELECT id, title, category, target_per_week, duration_min, preferred_window, active FROM goals ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) {
                out += Goal(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getInt(4), c.getString(5), c.getInt(6) == 1)
            }
        }
        return out
    }

    private fun queryBlocks(db: SQLiteDatabase, from: String, to: String): List<PlanBlock> {
        val out = mutableListOf<PlanBlock>()
        db.rawQuery(
            "SELECT id, date, start_min, end_min, title, category, goal_id, status, notes, calendar_synced FROM plan_blocks WHERE date >= ? AND date <= ? ORDER BY date ASC, start_min ASC",
            arrayOf(from, to)
        ).use { c ->
            while (c.moveToNext()) {
                out += PlanBlock(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3), c.getString(4), c.getString(5),
                    c.getLong(6), c.getString(7), c.getString(8), c.getInt(9) == 1)
            }
        }
        return out
    }

    private fun queryBlockById(db: SQLiteDatabase, id: Long): PlanBlock? {
        db.rawQuery(
            "SELECT id, date, start_min, end_min, title, category, goal_id, status, notes, calendar_synced FROM plan_blocks WHERE id = ?",
            arrayOf(id.toString())
        ).use { c ->
            if (!c.moveToNext()) return null
            return PlanBlock(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3), c.getString(4), c.getString(5),
                c.getLong(6), c.getString(7), c.getString(8), c.getInt(9) == 1)
        }
    }

    private fun queryLogs(db: SQLiteDatabase, from: String, to: String): List<ProgressLog> {
        val out = mutableListOf<ProgressLog>()
        db.rawQuery(
            "SELECT id, block_id, goal_id, date, category, status, actual_min, metric, created_at FROM progress_logs WHERE date >= ? AND date <= ? ORDER BY created_at DESC",
            arrayOf(from, to)
        ).use { c ->
            while (c.moveToNext()) {
                out += ProgressLog(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4), c.getString(5), c.getInt(6), c.getString(7), c.getLong(8))
            }
        }
        return out
    }

    private fun queryDumps(db: SQLiteDatabase, limit: Int): List<BrainDump> {
        val out = mutableListOf<BrainDump>()
        db.rawQuery("SELECT id, tag, text, created_at FROM brain_dumps ORDER BY created_at DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                out += BrainDump(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))
            }
        }
        return out
    }
}
