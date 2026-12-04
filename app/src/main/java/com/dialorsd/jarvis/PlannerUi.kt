package com.dialorsd.jarvis

import android.content.Intent
import android.provider.Settings as SysSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

private val GreenOk = Color(0xFF2FBF71)
private val AmberWarn = Color(0xFFFFC48A)
private val TextLight = Color(0xFFDCEBF0)

// ---------------------------------------------------------------- PLAN TAB

@Composable
fun PlanTab() {
    val ctx = LocalContext.current
    var dayOffset by remember { mutableIntStateOf(0) } // 0 = today, 1 = tomorrow
    var showAdd by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newStart by remember { mutableStateOf("18:00") }
    var newDur by remember { mutableStateOf("60") }
    var newCat by remember { mutableStateOf(PlanCategory.TRAINING) }

    val targetDate = remember(dayOffset) { LocalDate.now().plusDays(dayOffset.toLong()).toString() }
    val dayBlocks = PlannerStore.blocks.filter { it.date == targetDate }
    val freeSlots = remember(targetDate, PlannerStore.blocks.size) {
        runCatching { PlannerStore.freeSlotsForDate(ctx, targetDate, 30) }.getOrDefault(emptyList())
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = dayOffset == 0, onClick = { dayOffset = 0 }, label = { Text("TODAY", fontFamily = FontFamily.Monospace) })
            FilterChip(selected = dayOffset == 1, onClick = { dayOffset = 1 }, label = { Text("TOMORROW", fontFamily = FontFamily.Monospace) })
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { showAdd = !showAdd }) { Text(if (showAdd) "CLOSE" else "+ BLOCK") }
        }

        // Free windows strip
        if (freeSlots.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Panel).padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text(
                    "FREE SLOTS: " + freeSlots.take(4).joinToString("  ·  ") { it.format() },
                    color = Dim, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 2
                )
            }
        }

        if (showAdd) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel)
                    .border(1.dp, Cyan.copy(alpha = 0.35f), RoundedCornerShape(10.dp)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(newTitle, { newTitle = it }, Modifier.fillMaxWidth(), label = { Text("Title (e.g. Strength training, Kotlin study)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newStart, { newStart = it.take(5) }, Modifier.weight(1f), label = { Text("Start HH:MM") }, singleLine = true)
                    OutlinedTextField(newDur, { newDur = it.filter { c -> c.isDigit() }.take(3) }, Modifier.weight(1f), label = { Text("Minutes") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(PlanCategory.TRAINING, PlanCategory.STUDY, PlanCategory.MEETING, PlanCategory.HABIT).forEach { cat ->
                        FilterChip(selected = newCat == cat, onClick = { newCat = cat }, label = { Text(cat.uppercase(), fontSize = 10.sp) })
                    }
                }
                Button(onClick = {
                    val sMin = PlannerLogic.parseHHMM(newStart) ?: (18 * 60)
                    val dur = (newDur.toIntOrNull() ?: 60).coerceIn(10, 360)
                    if (newTitle.isNotBlank()) {
                        PlannerStore.addBlock(ctx, targetDate, sMin, sMin + dur, newTitle, newCat, syncCalendar = true, remind = true)
                        newTitle = ""; showAdd = false
                    }
                }) { Text("SAVE BLOCK") }
            }
        }

        if (dayBlocks.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    "No blocks planned for $targetDate.\nAsk Jarvis: \"Plan my tomorrow: 1h training and 2h studying\"",
                    color = Dim, fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(dayBlocks, key = { it.id }) { b ->
                    val accent = when (b.status) {
                        BlockStatus.DONE -> GreenOk
                        BlockStatus.PARTIAL -> AmberWarn
                        BlockStatus.SKIPPED -> Color(0xFFE5484D)
                        else -> Cyan
                    }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel)
                            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp)).padding(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${PlannerLogic.fmtMin(b.startMin)}–${PlannerLogic.fmtMin(b.endMin)}",
                                color = accent, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text(b.category.uppercase(), color = Dim, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                            Spacer(Modifier.weight(1f))
                            Text(b.status, color = accent, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(b.title, color = TextLight, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        if (b.notes.isNotBlank()) Text(b.notes, color = Dim, fontSize = 12.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            if (b.status == BlockStatus.PENDING) {
                                TextButton(onClick = {
                                    Timers.add(ctx, (b.durationMin * 60L).coerceAtLeast(60L), b.title)
                                    Store.addMessage("note", "Focus timer started for \"${b.title}\" (${b.durationMin} min).")
                                }) { Text("FOCUS", color = Cyan, fontSize = 11.sp) }
                                TextButton(onClick = { PlannerStore.setBlockStatus(ctx, b.id, BlockStatus.DONE) }) { Text("DONE", color = GreenOk, fontSize = 11.sp) }
                                TextButton(onClick = { PlannerStore.setBlockStatus(ctx, b.id, BlockStatus.SKIPPED) }) { Text("SKIP", color = AmberWarn, fontSize = 11.sp) }
                            }
                            TextButton(onClick = { PlannerStore.deleteBlock(ctx, b.id) }) { Text("DEL", color = Dim, fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- PROGRESS TAB

@Composable
fun ProgressTab() {
    val ctx = LocalContext.current
    val stats = remember(PlannerStore.blocks.size, PlannerStore.blocks.map { it.status }) {
        PlannerStore.weeklyStats(ctx)
    }
    var dumpInput by remember { mutableStateOf("") }
    var dumpTag by remember { mutableStateOf("idea") }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel)
                    .border(1.dp, Cyan.copy(alpha = 0.4f), RoundedCornerShape(12.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("7-DAY PROGRESS", color = Cyan, fontFamily = FontFamily.Monospace, fontSize = 12.sp, letterSpacing = 2.sp, modifier = Modifier.weight(1f))
                    Text("${stats.streakDays}d STREAK", color = GreenOk, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Text("${stats.completionPct}%  (${stats.doneBlocks}/${stats.totalBlocks} blocks · ${"%.1f".format(stats.totalDoneMinutes / 60.0)}h)",
                    color = TextLight, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                LinearProgressIndicator(
                    progress = { stats.completionPct / 100f },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = GreenOk, trackColor = Bg
                )
                stats.byCategory.forEach { cs ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(cs.category.uppercase(), color = Dim, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text("${cs.doneBlocks}/${cs.totalBlocks} · ${cs.doneMinutes} min", color = TextLight, fontSize = 12.sp)
                    }
                }
                if (stats.patterns.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    stats.patterns.forEach { p -> Text("• $p", color = AmberWarn, fontSize = 12.sp) }
                }
                OutlinedButton(onClick = {
                    WeeklyCoach.runNow(ctx.applicationContext)
                    Store.addMessage("note", "Weekly coaching review started.")
                }) { Text("RUN WEEKLY COACHING NOW", fontSize = 11.sp) }
            }
        }

        // Active Goals
        item {
            Text("GOALS (${PlannerStore.goals.size})", color = Cyan, fontFamily = FontFamily.Monospace, fontSize = 12.sp, letterSpacing = 2.sp)
        }
        if (PlannerStore.goals.isEmpty()) {
            item { Hint("No recurring goals yet. Tell Jarvis: \"Add a goal: strength training 4 times a week for 60 minutes.\"") }
        } else {
            items(PlannerStore.goals, key = { it.id }) { g ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Panel).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(g.title, color = TextLight, fontSize = 14.sp)
                        Text("${g.category} · ${g.targetPerWeek}x/week · ${g.durationMin} min (${g.preferredWindow})", color = Dim, fontSize = 11.sp)
                    }
                    TextButton(onClick = { PlannerStore.deleteGoal(ctx, g.id) }) { Text("DEL", color = Dim, fontSize = 11.sp) }
                }
            }
        }

        // Quick Brain-Dump
        item {
            Text("QUICK BRAIN-DUMP (${PlannerStore.dumps.size})", color = Cyan, fontFamily = FontFamily.Monospace, fontSize = 12.sp, letterSpacing = 2.sp)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(dumpInput, { dumpInput = it }, Modifier.weight(1f), placeholder = { Text("Quick idea or thought…") }, singleLine = true)
                Button(onClick = {
                    if (dumpInput.isNotBlank()) {
                        PlannerStore.addBrainDump(ctx, dumpTag, dumpInput)
                        dumpInput = ""
                    }
                }) { Text("ADD") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                listOf("idea", "training", "study", "thought").forEach { tag ->
                    FilterChip(selected = dumpTag == tag, onClick = { dumpTag = tag }, label = { Text(tag.uppercase(), fontSize = 10.sp) })
                }
            }
        }
        items(PlannerStore.dumps.take(15), key = { it.id }) { d ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Panel).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("[${d.tag.uppercase()}] ${d.text}", color = TextLight, fontSize = 13.sp)
                }
                TextButton(onClick = { PlannerStore.deleteBrainDump(ctx, d.id) }) { Text("DEL", color = Dim, fontSize = 11.sp) }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

// ---------------------------------------------------------------- SETTINGS V5 SECTIONS

@Composable
fun WakeAndCalibSection(settings: Settings, openCalibration: () -> Unit) {
    val ctx = LocalContext.current
    var wakeOn by remember { mutableStateOf(settings.wakeWordOn) }
    var tokenSaver by remember { mutableStateOf(settings.tokenSaver) }
    var localRouter by remember { mutableStateOf(settings.localRouterOn) }
    val wakeRunning by WakeWordService.running

    Hint("Summon Jarvis without opening the app: either set Jarvis as your phone's Default Digital Assistant (0% battery, " +
        "long-press power/home or swipe from corner) or enable Always-Listening Wake Word (\"Hey Jarvis\" / \"Джарвіс\", " +
        "gated locally so silence uses zero tokens).")

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = openCalibration) { Text(if (settings.calibDone) "RE-CALIBRATE VOICE" else "CALIBRATE VOICE") }
        OutlinedButton(onClick = { open(ctx, Intent(SysSettings.ACTION_VOICE_INPUT_SETTINGS)) }) { Text("DEFAULT ASSISTANT") }
    }
    if (settings.calibDone) {
        Text("Calibrated: floor ${"%.1f".format(settings.calibRoomDb)} dB · voice ${"%.1f".format(settings.calibVoiceDb)} dB · barge-in +${"%.1f".format(settings.calibEchoExtraDb)} dB",
            color = GreenOk, fontSize = 12.sp)
    }

    SwitchRow(
        "Always-listening wake word",
        if (wakeRunning) "Active: listening locally for \"Hey Jarvis\" / \"Джарвіс\"." else "Runs a local silence-gated mic service (needs Groq key for wake check).",
        wakeOn
    ) { on ->
        wakeOn = on
        settings.wakeWordOn = on
        if (on) WakeWordService.start(ctx) else WakeWordService.stop(ctx)
    }

    SwitchRow(
        "Token-saver mode",
        "Trims chat history to 6 turns and compresses Live context earlier (8K -> 3.5K tokens).",
        tokenSaver
    ) { tokenSaver = it; settings.tokenSaver = it }

    SwitchRow(
        "Zero-token local router (YT Music, timers, dumps)",
        "Handles play/pause/skip/volume, quick timers, brain-dumps, plan done, time and battery locally with 0 API tokens.",
        localRouter
    ) { localRouter = it; settings.localRouterOn = it }
}

@Composable
fun WeeklyCoachSection(settings: Settings) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(settings.weeklyCoachOn) }
    var call by remember { mutableStateOf(settings.weeklyCoachCall) }
    var time by remember { mutableStateOf("%02d:%02d".format(settings.weeklyCoachTime / 60, settings.weeklyCoachTime % 60)) }
    fun parse(t: String): Int? {
        val m = Regex("""^\s*(\d{1,2})[:.](\d{2})\s*$""").find(t) ?: return null
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
        return if (h in 0..23 && mi in 0..59) h * 60 + mi else null
    }
    fun resched() { val app = ctx.applicationContext; Thread { runCatching { WeeklyCoach.schedule(app) } }.start() }

    SwitchRow(
        "Sunday weekly coaching",
        "Reviews your 7-day completion rate, streaks, skipped-time patterns and recent brain-dumps.",
        on
    ) { on = it; settings.weeklyCoachOn = it; resched() }

    OutlinedTextField(
        time,
        { t -> time = t.take(5); parse(time)?.let { settings.weeklyCoachTime = it; resched() } },
        Modifier.fillMaxWidth(),
        label = { Text("Sunday time (HH:MM, 24-hour)") },
        singleLine = true,
        isError = parse(time) == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )

    SwitchRow("Ring instead", "Phone you for the Sunday coaching review instead of a notification.", call) {
        call = it; settings.weeklyCoachCall = it
    }
    OutlinedButton(onClick = { WeeklyCoach.runNow(ctx.applicationContext) }) { Text("RUN WEEKLY COACHING NOW") }
}
