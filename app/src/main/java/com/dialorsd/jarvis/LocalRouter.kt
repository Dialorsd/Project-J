package com.dialorsd.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Zero-token local command router.
 * Pure Kotlin matching in [LocalRouterLogic] (JVM unit-tested in LocalRouterTest.kt) so common
 * YouTube Music controls, quick timers, brain-dumps, plan check-offs, and time/battery queries
 * execute locally in <50 ms without calling Gemini or Groq.
 */

sealed class LocalCommand {
    enum class MediaAction { PLAY_PAUSE, PLAY, PAUSE, NEXT, PREV, VOL_UP, VOL_DOWN, MUTE }
    data class Media(val action: MediaAction) : LocalCommand()
    data class QuickTimer(val seconds: Long, val label: String) : LocalCommand()
    data class BrainDumpCmd(val tag: String, val text: String) : LocalCommand()
    data class MarkPlanDone(val query: String) : LocalCommand()
    object CheckTime : LocalCommand()
    object CheckBattery : LocalCommand()
}

object LocalRouterLogic {
    private val TIMER_EN = Regex(
        """^(?:set\s+(?:a\s+)?)?timer\s+(?:for\s+)?(\d+)\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours)(?:\s+(?:for|called|named)?\s*(.+))?$""",
        RegexOption.IGNORE_CASE
    )
    private val TIMER_UK = Regex(
        """^(?:постав\s+)?таймер\s+(?:на\s+)?(\d+)\s*(с|сек|секунд\p{L}*|хв|хвилин\p{L}*|год|годин\p{L}*)(?:\s+(.+))?$""",
        RegexOption.IGNORE_CASE
    )
    private val DUMP_EN = Regex("""^(?:brain\s*dump|quick\s*thought|thought|idea)\s*[:,\-]?\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val DUMP_UK = Regex("""^(?:думка|ідея|занотуй\s+ідею|запиши\s+думку)\s*[:,\-]?\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val DONE_EN = Regex("""^(?:mark\s+)?(?:done|finished|completed)\s+(?:with\s+)?(?:my\s+)?(.+?)(?:\s+done)?$""", RegexOption.IGNORE_CASE)
    private val DONE_UK = Regex("""^(?:виконав|виконала|закінчив|закінчила|готово|познач\s+виконаним)\s+(.+)$""", RegexOption.IGNORE_CASE)

    fun match(raw: String): LocalCommand? {
        val t = raw.trim().trimEnd('.', '!', '?').replace(Regex("""\s+"""), " ")
        if (t.isBlank()) return null
        val low = t.lowercase()

        // ---- YouTube Music / Media playback ----
        when {
            low in setOf("pause", "pause music", "pause youtube music", "stop music", "пауза", "постав на паузу", "зупини музику") ->
                return LocalCommand.Media(LocalCommand.MediaAction.PAUSE)
            low in setOf("play", "resume", "play music", "resume music", "continue music", "продовж музику", "увімкни музику", "грай") ->
                return LocalCommand.Media(LocalCommand.MediaAction.PLAY)
            low in setOf("next", "next song", "next track", "skip", "skip song", "skip track", "наступний трек", "наступна пісня", "далі") ->
                return LocalCommand.Media(LocalCommand.MediaAction.NEXT)
            low in setOf("previous", "prev", "previous song", "previous track", "go back", "попередній трек", "попередня пісня") ->
                return LocalCommand.Media(LocalCommand.MediaAction.PREV)
            low in setOf("volume up", "louder", "turn it up", "голосніше", "додай гучності") ->
                return LocalCommand.Media(LocalCommand.MediaAction.VOL_UP)
            low in setOf("volume down", "quieter", "turn it down", "тихіше", "зменш гучність") ->
                return LocalCommand.Media(LocalCommand.MediaAction.VOL_DOWN)
            low in setOf("mute music", "mute media", "вимкни звук") ->
                return LocalCommand.Media(LocalCommand.MediaAction.MUTE)
        }

        // ---- Time / Battery ----
        if (low in setOf("what time is it", "time", "current time", "котра година", "яка година", "час")) {
            return LocalCommand.CheckTime
        }
        if (low in setOf("battery", "battery level", "check battery", "заряд", "заряд батареї", "скільки батареї")) {
            return LocalCommand.CheckBattery
        }

        // ---- Quick Timer ----
        TIMER_EN.matchEntire(t)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return null
            val unit = m.groupValues[2].lowercase()
            val secs = when {
                unit.startsWith("h") -> n * 3600
                unit.startsWith("m") -> n * 60
                else -> n
            }
            if (secs in 1..(7L * 24 * 3600)) {
                return LocalCommand.QuickTimer(secs, m.groupValues[3].trim())
            }
        }
        TIMER_UK.matchEntire(t)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return null
            val unit = m.groupValues[2].lowercase()
            val secs = when {
                unit.startsWith("год") -> n * 3600
                unit.startsWith("хв") -> n * 60
                else -> n
            }
            if (secs in 1..(7L * 24 * 3600)) {
                return LocalCommand.QuickTimer(secs, m.groupValues[3].trim())
            }
        }

        // ---- Quick Brain-Dump ----
        DUMP_EN.matchEntire(t)?.let { m ->
            val tag = if (low.startsWith("idea")) "idea" else "thought"
            val body = m.groupValues[1].trim()
            if (body.length >= 2) return LocalCommand.BrainDumpCmd(tag, body)
        }
        DUMP_UK.matchEntire(t)?.let { m ->
            val tag = if (low.contains("іде")) "idea" else "thought"
            val body = m.groupValues[1].trim()
            if (body.length >= 2) return LocalCommand.BrainDumpCmd(tag, body)
        }

        // ---- Quick Plan Check-off ----
        DONE_EN.matchEntire(t)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.length in 2..40) return LocalCommand.MarkPlanDone(q)
        }
        DONE_UK.matchEntire(t)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.length in 2..40) return LocalCommand.MarkPlanDone(q)
        }

        return null
    }
}

/** Android executor for [LocalCommand]. Returns a spoken reply if handled locally, or null to fall through to LLM. */
object LocalRouter {
    fun tryHandle(ctx: Context, text: String): String? {
        val s = Settings(ctx)
        if (!s.localRouterOn) return null
        val cmd = LocalRouterLogic.match(text) ?: return null
        val uk = hasCyrillic(text)
        return when (cmd) {
            is LocalCommand.Media -> {
                executeMedia(ctx, cmd.action)
                mediaReply(cmd.action, uk)
            }
            is LocalCommand.QuickTimer -> {
                val t = Timers.add(ctx, cmd.seconds, cmd.label)
                if (uk) "Таймер «${t.label}» на ${Timers.formatDuration(cmd.seconds)}, сер."
                else "Timer \"${t.label}\" set for ${Timers.formatDuration(cmd.seconds)}, sir."
            }
            is LocalCommand.BrainDumpCmd -> {
                PlannerStore.addBrainDump(ctx, cmd.tag, cmd.text)
                if (uk) "Записав у швидкі думки, сер." else "Captured in your brain dump, sir."
            }
            is LocalCommand.MarkPlanDone -> {
                val updated = PlannerStore.markMatchingBlockDone(ctx, cmd.query)
                // Only intercept if a real planned block matched; otherwise let the LLM answer normally.
                if (updated == null) return null
                if (uk) "Позначив «${updated.title}» як виконане, сер."
                else "Marked \"${updated.title}\" as done, sir."
            }
            LocalCommand.CheckTime -> {
                val now = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                if (uk) "Зараз $now, сер." else "It is $now, sir."
            }
            LocalCommand.CheckBattery -> {
                val pct = batteryPercent(ctx)
                if (pct < 0) null
                else if (uk) "Заряд батареї $pct%, сер." else "Battery is at $pct percent, sir."
            }
        }
    }

    fun executeMedia(ctx: Context, action: LocalCommand.MediaAction): String {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return "audio service unavailable"
        fun key(code: Int) {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        when (action) {
            LocalCommand.MediaAction.PLAY_PAUSE -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            LocalCommand.MediaAction.PLAY -> key(KeyEvent.KEYCODE_MEDIA_PLAY)
            LocalCommand.MediaAction.PAUSE -> key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            LocalCommand.MediaAction.NEXT -> key(KeyEvent.KEYCODE_MEDIA_NEXT)
            LocalCommand.MediaAction.PREV -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            LocalCommand.MediaAction.VOL_UP -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            LocalCommand.MediaAction.VOL_DOWN -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            LocalCommand.MediaAction.MUTE -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        }
        return action.name.lowercase()
    }

    fun mediaReply(action: LocalCommand.MediaAction, uk: Boolean): String = when (action) {
        LocalCommand.MediaAction.PAUSE -> if (uk) "На паузі, сер." else "Paused, sir."
        LocalCommand.MediaAction.PLAY, LocalCommand.MediaAction.PLAY_PAUSE -> if (uk) "Відтворюю, сер." else "Playing, sir."
        LocalCommand.MediaAction.NEXT -> if (uk) "Наступний трек, сер." else "Skipping ahead, sir."
        LocalCommand.MediaAction.PREV -> if (uk) "Попередній трек, сер." else "Previous track, sir."
        LocalCommand.MediaAction.VOL_UP -> if (uk) "Голосніше, сер." else "Volume up, sir."
        LocalCommand.MediaAction.VOL_DOWN -> if (uk) "Тихіше, сер." else "Volume down, sir."
        LocalCommand.MediaAction.MUTE -> if (uk) "Звук вимкнено, сер." else "Muted, sir."
    }

    private fun batteryPercent(ctx: Context): Int {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return -1
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) (level * 100) / scale else -1
    }
}
