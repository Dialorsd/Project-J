package com.dialorsd.jarvis

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Weekly Coaching & Pattern Review: runs every Sunday evening (configurable time) via notification
 * or an incoming call from Jarvis. Analyzes the past 7 days of PlannerStore blocks/logs/streaks
 * and proposes 1-2 concrete adjustments for next week.
 */
object WeeklyCoach {
    private const val REQ = 900_401
    private const val NOTIF = 900_402
    private const val CH = "jarvis_weekly_coach"
    const val ACTION_WEEKLY = "com.dialorsd.jarvis.WEEKLY_COACH"

    private fun pi(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, REQ, Intent(ctx, WeeklyCoachReceiver::class.java).setAction(ACTION_WEEKLY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Arms or cancels the next Sunday evening alarm. */
    fun schedule(ctx: Context) {
        val s = Settings(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        if (!s.weeklyCoachOn) {
            am.cancel(pi(ctx))
            return
        }
        val now = LocalDateTime.now()
        val targetTime = LocalTime.of(s.weeklyCoachTime / 60, s.weeklyCoachTime % 60)
        var daysUntilSunday = (DayOfWeek.SUNDAY.value - now.dayOfWeek.value + 7) % 7
        var at = now.toLocalDate().plusDays(daysUntilSunday.toLong()).atTime(targetTime)
        if (!at.isAfter(now.plusSeconds(30))) {
            at = at.plusWeeks(1)
        }
        Timers.wakeAt(ctx, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi(ctx), alarmClock = false)
    }

    fun runNow(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<WeeklyCoachWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        WorkManager.getInstance(ctx).enqueue(req)
    }

    /** Builds the spoken/written coaching review from 7-day PlannerStore facts. Blocking (network). */
    fun coachingText(ctx: Context, uk: Boolean): String {
        val s = Settings(ctx)
        val facts = PlannerStore.weeklyFacts(ctx)
        val lang = if (uk) "Ukrainian" else "English"
        val sys = Brain.character(s) + Brain.memoryBlock() + """

It is the weekly Sunday coaching review. Here are the user's real progress stats and patterns for the past 7 days:
$facts

Write a concise, motivating coaching review in $lang as you would speak it on the phone (4-6 short sentences, no markdown or lists):
1. Highlight what went well (completion rate, streak, consistent categories).
2. Call out any skipped-time pattern honestly and suggest 1-2 concrete schedule adjustments for next week.
3. Briefly mention a relevant brain-dump idea if there is one worth acting on.
Output ONLY a JSON object: {"say": "..."}"""
        val said = runCatching {
            Brain.parseReply(Brain.generate(s, sys, listOf("user" to "(Weekly coaching time.)"), json = true)).say
        }.getOrNull()
        return said?.takeIf { it.isNotBlank() }
            ?: ((if (uk) "Тижневий огляд, сер. " else "Your weekly coaching review, sir. ") + facts.replace('\n', ' '))
    }

    fun deliverAsNotification(ctx: Context) {
        val uk = Store.lastLanguageIsUkrainian()
        val text = coachingText(ctx, uk)
        Store.addMessage("jarvis", text)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH, "Weekly coaching", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(if (uk) "Тижневий коучинг Jarvis" else "Jarvis Weekly Coaching")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIF, n) }
    }
}

class WeeklyCoachReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WeeklyCoach.ACTION_WEEKLY) return
        if (Settings(context).weeklyCoachOn) WeeklyCoach.runNow(context)
        WeeklyCoach.schedule(context)
    }
}

class WeeklyCoachWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (Settings(ctx).weeklyCoachCall) withContext(Dispatchers.IO) {
            val call = CallInfo(Store.nextId(), "weekly", "Weekly coaching", "")
            Store.putCall(call)
            Caller.ring(ctx, call)
        } else withContext(Dispatchers.IO) {
            WeeklyCoach.deliverAsNotification(ctx)
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        Caller.createChannels(applicationContext)
        val n = NotificationCompat.Builder(applicationContext, Caller.CH_WORK)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis is preparing your weekly coaching")
            .setOngoing(true)
            .build()
        return ForegroundInfo(900_403, n)
    }
}
