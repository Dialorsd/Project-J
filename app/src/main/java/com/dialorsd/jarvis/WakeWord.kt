package com.dialorsd.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Hands-free summoning of Jarvis without opening the app:
 *  1) [AssistActivity]: handles android.intent.action.ASSIST so Jarvis can be selected as the phone's
 *     Default Digital Assistant (long-press power/home or corner swipe -> instant listening, 0% battery).
 *  2) [WakeWordService]: optional Always-Listening foreground service using calibrated [VoiceGate]
 *     (0 tokens during silence). Only when a voiced burst occurs does it verify the wake phrase
 *     ("Hey Jarvis" / "Jarvis" / "Джарвіс") and either execute an inline command or launch a conversation.
 */

object WakeWordLogic {
    private val WAKE_PREFIXES = listOf(
        "hey jarvis", "ok jarvis", "okay jarvis", "yo jarvis", "jarvis",
        "ей джарвіс", "привіт джарвіс", "окей джарвіс", "слухай джарвіс", "джарвіс",
        "эй джарвис", "привет джарвис", "джарвис",
    )

    /**
     * Returns null if [transcript] does not contain the wake word; otherwise returns the trailing
     * inline command (may be empty if the user only said "Hey Jarvis").
     */
    fun extractCommand(transcript: String): String? {
        val norm = Whisper.normalize(transcript)
        if (norm.isBlank()) return null
        for (p in WAKE_PREFIXES) {
            val idx = norm.indexOf(p)
            if (idx >= 0) {
                val after = norm.substring(idx + p.length).trim()
                return after
            }
        }
        return null
    }
}

/**
 * Transparent entry point for Android's Default Digital Assistant trigger (ACTION_ASSIST).
 * Opens MainActivity directly into voice listening (or Live mode) from any screen.
 */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Settings(this)
        val action = if (s.mainMode == MainMode.LIVE || s.mainMode == MainMode.GROQ) {
            MainActivity.ACTION_LIVE
        } else {
            MainActivity.ACTION_LISTEN
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }
}

/** Foreground service listening for "Hey Jarvis" / "Джарвіс" using calibrated local VoiceGate (0 tokens on silence). */
class WakeWordService : Service() {
    companion object {
        const val ACTION_STOP = "com.dialorsd.jarvis.WAKE_STOP"
        private const val CH_WAKE = "jarvis_wake"
        private const val NOTIF_ID = 45

        val running = mutableStateOf(false)
        @Volatile var pausedForSession = false

        fun start(ctx: Context) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Store.addMessage("note", "Wake word needs the microphone permission.")
                return
            }
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java))
            }.onFailure {
                Store.addMessage("note", "Could not start wake-word service: ${it.message}")
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_STOP)) }
        }
    }

    @Volatile private var stopped = false
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopped = true
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CH_WAKE, "Wake word listening", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Listens locally for \"Hey Jarvis\" (zero tokens during silence)"
            }
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopPi = PendingIntent.getService(this, 2, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CH_WAKE)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle("Jarvis wake word active")
            .setContentText("Say \"Hey Jarvis\" or \"Джарвіс\" (local silence gate)")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_stat_jarvis, "Stop", stopPi)
            .build()
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, n,
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            )
        } catch (e: Exception) {
            Store.addMessage("note", "Wake-word service could not start (${e.message}). Open Jarvis and toggle it again.")
            stopSelf()
            return START_NOT_STICKY
        }
        running.value = true
        if (worker?.isAlive != true) {
            stopped = false
            worker = Thread({ listenLoop() }, "jarvis-wake").also { it.start() }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun listenLoop() {
        val rate = 16000
        val chunk = rate / 25 * 2 // 40 ms
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val buf = ByteArray(chunk)
        val s = Settings(applicationContext)
        val cutter = UtteranceCutter(
            rate = rate,
            sensitivity = s.liveGateSensitivity,
            maxMs = 4500,
            minSpeechMs = 240,
            echoExtraDb = s.calibEchoExtraDb.toDouble()
        )
        var rec: AudioRecord? = null
        var ns: NoiseSuppressor? = null

        fun releaseMic() {
            runCatching { rec?.stop() }
            runCatching { ns?.release() }
            runCatching { rec?.release() }
            ns = null; rec = null
        }

        try {
            while (!stopped && !Thread.currentThread().isInterrupted) {
                // Yield the microphone cleanly whenever a Live / Hands-Free conversation is active.
                if (LiveSession.active || pausedForSession) {
                    if (rec != null) { releaseMic(); cutter.reset() }
                    Thread.sleep(250)
                    continue
                }
                if (rec == null) {
                    val r = runCatching {
                        AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, chunk * 8))
                    }.getOrNull()
                    if (r == null || r.state != AudioRecord.STATE_INITIALIZED) {
                        r?.release()
                        Thread.sleep(1000)
                        continue
                    }
                    rec = r
                    runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.let { it.enabled = true; ns = it } }
                    runCatching { r.startRecording() }
                }
                val r = rec ?: continue
                var n = 0
                while (n < chunk) {
                    val got = r.read(buf, n, chunk - n)
                    if (got <= 0) break
                    n += got
                }
                if (n <= 0) { Thread.sleep(20); continue }
                val res = cutter.feed(buf, n)
                res.utterance?.let { u ->
                    // Short voiced burst detected: verify wake phrase off the capture thread.
                    verifyWakeBurst(u)
                }
            }
        } catch (_: InterruptedException) {
        } finally {
            releaseMic()
        }
    }

    private fun verifyWakeBurst(u: UtteranceCutter.Utterance) {
        val ctx = applicationContext
        val s = Settings(ctx)
        if (s.groqKey.isBlank() || GroqLimits.check("stt") != null) return
        Jarvis.scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { GroqApi.transcribe(s, Wav.encode(u.pcm, 16000), u.pcm.size / 32000.0) }.getOrNull()
            } ?: return@launch
            if (Whisper.isJunk(text, u.speechMs, u.peakDb)) return@launch
            val cmd = WakeWordLogic.extractCommand(text) ?: return@launch
            // Wake word matched!
            if (cmd.isNotBlank()) {
                val localReply = LocalRouter.tryHandle(ctx, cmd)
                if (localReply != null) {
                    Store.addMessage("user", cmd)
                    Store.addMessage("jarvis", localReply)
                    Voice.speak(ctx, localReply)
                    return@launch
                }
            }
            // Start voice conversation (bring MainActivity to front so microphone FGS rules are always satisfied).
            val launch = Intent(ctx, MainActivity::class.java)
                .setAction(MainActivity.ACTION_LIVE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            runCatching { startActivity(launch) }
            if (cmd.isNotBlank()) {
                Jarvis.send(ctx, cmd)
            }
        }
    }

    override fun onDestroy() {
        stopped = true
        worker?.interrupt()
        running.value = false
        super.onDestroy()
    }
}
