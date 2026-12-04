package com.dialorsd.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/*
 * Pure Kotlin calibration math (JVM unit-tested in VoiceCalibTest.kt) + guided 3-step Android
 * microphone / background-music / barge-in calibration wizard.
 */

data class CalibResult(
    val roomFloorDb: Double,
    val voiceDb: Double,
    val echoBleedDb: Double,
    val sensitivity: Float,
    val echoExtraDb: Double,
)

object VoiceCalibLogic {
    /** Percentile [p] in 0..1 of a sorted or unsorted list of dBFS samples. */
    fun percentile(samples: List<Double>, p: Double): Double {
        if (samples.isEmpty()) return -60.0
        val sorted = samples.sorted()
        val idx = ((sorted.size - 1) * p.coerceIn(0.0, 1.0)).roundToInt()
        return sorted[idx.coerceIn(0, sorted.lastIndex)]
    }

    /**
     * Computes optimal [VoiceGate] parameters from the 3 calibration stages:
     *  - [roomDbs]: frames recorded in silence (or with normal YouTube Music playback)
     *  - [voiceDbs]: frames recorded while the user speaks normally
     *  - [echoDbs]: frames recorded while Jarvis speaks through the loudspeaker (no user speech)
     */
    fun compute(roomDbs: List<Double>, voiceDbs: List<Double>, echoDbs: List<Double>): CalibResult {
        val roomFloor = percentile(roomDbs, 0.85).coerceIn(-85.0, -25.0)
        // Take the upper voiced frames so pauses between words don't drag down the user's speech level.
        val voiceLevel = percentile(voiceDbs, 0.80).coerceIn(roomFloor + 4.0, -5.0)
        val echoBleed = if (echoDbs.isEmpty()) roomFloor + 6.0
        else percentile(echoDbs, 0.90).coerceIn(roomFloor, -10.0)

        // Desired margin above room floor sits ~45% of the way from room floor to the user's voice.
        // VoiceGate.marginDb() = 18 - 12 * sensitivity -> sensitivity = (18 - targetMargin) / 12.
        val snr = (voiceLevel - roomFloor).coerceAtLeast(4.0)
        val targetMargin = (snr * 0.45).coerceIn(6.0, 18.0)
        val sensitivity = ((18.0 - targetMargin) / 12.0).toFloat().coerceIn(0.05f, 0.95f)

        // While Jarvis speaks, require the user to exceed the speaker bleed by at least 3 dB,
        // without pushing the barge-in threshold above the user's own voice.
        val baseThreshold = roomFloor + targetMargin
        val neededEchoExtra = (echoBleed + 3.0 - baseThreshold).coerceIn(4.0, 18.0)
        return CalibResult(
            roomFloorDb = roomFloor,
            voiceDb = voiceLevel,
            echoBleedDb = echoBleed,
            sensitivity = sensitivity,
            echoExtraDb = neededEchoExtra,
        )
    }

    /** Maps a dBFS level (-75..-10) to a 0..1 UI meter bar. */
    fun dbToMeter(db: Double): Float = ((db + 75.0) / 65.0).toFloat().coerceIn(0f, 1f)
}

/** Captures 16 kHz mono PCM frames for [durationMs] and returns per-40ms dBFS values. */
object VoiceCalibrator {
    @SuppressLint("MissingPermission")
    suspend fun recordLevels(
        ctx: Context,
        durationMs: Int,
        useCommunication: Boolean = true,
        onLevel: (Float, Double) -> Unit,
    ): List<Double> = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return@withContext emptyList()
        }
        val rate = 16000
        val chunk = rate / 25 * 2 // 40 ms
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val source = if (useCommunication) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
        val rec = runCatching {
            AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, chunk * 8))
        }.getOrNull() ?: return@withContext emptyList()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return@withContext emptyList()
        }
        val effects = mutableListOf<android.media.audiofx.AudioEffect>()
        runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.let { it.enabled = true; effects += it } }
        runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.let { it.enabled = true; effects += it } }
        val buf = ByteArray(chunk)
        val out = mutableListOf<Double>()
        val deadline = System.currentTimeMillis() + durationMs
        try {
            rec.startRecording()
            while (System.currentTimeMillis() < deadline) {
                var n = 0
                while (n < chunk) {
                    val r = rec.read(buf, n, chunk - n)
                    if (r <= 0) break
                    n += r
                }
                if (n <= 0) continue
                val (db, _) = VoiceGate.analyse(buf, n)
                out += db
                val meter = VoiceCalibLogic.dbToMeter(db)
                Store.runOnMain { onLevel(meter, db) }
            }
        } finally {
            runCatching { rec.stop() }
            effects.forEach { runCatching { it.release() } }
            rec.release()
        }
        out
    }
}

@Composable
fun VoiceCalibrationScreen(settings: Settings, close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) } // 0=intro, 1=room, 2=voice, 3=echo, 4=done
    var running by remember { mutableStateOf(false) }
    var meter by remember { mutableFloatStateOf(0f) }
    var liveDb by remember { mutableStateOf(-75.0) }
    var roomDbs by remember { mutableStateOf<List<Double>>(emptyList()) }
    var voiceDbs by remember { mutableStateOf<List<Double>>(emptyList()) }
    var echoDbs by remember { mutableStateOf<List<Double>>(emptyList()) }
    var result by remember { mutableStateOf<CalibResult?>(null) }
    var statusText by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            job?.cancel()
            Voice.stop()
        }
    }

    fun hasMic() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun runCalibration() {
        if (!hasMic()) {
            statusText = "Microphone permission is required. Start a voice session once to grant it."
            return
        }
        job?.cancel()
        job = scope.launch {
            running = true
            result = null
            val am = ctx.getSystemService(AudioManager::class.java)
            val prevMode = am?.mode ?: AudioManager.MODE_NORMAL
            runCatching { am?.mode = AudioManager.MODE_IN_COMMUNICATION }
            try {
                // Step 1: ambient / music noise floor
                step = 1
                statusText = "Stay quiet for 3 seconds (if you listen to YouTube Music while using Jarvis, keep it playing at normal volume)."
                roomDbs = VoiceCalibrator.recordLevels(ctx, 3000) { m, db -> meter = m; liveDb = db }

                // Step 2: user's normal speaking voice
                step = 2
                statusText = "Speak normally for 4 seconds:\n\"Jarvis, plan my training and studying for tomorrow.\""
                voiceDbs = VoiceCalibrator.recordLevels(ctx, 4000) { m, db -> meter = m; liveDb = db }

                // Step 3: speaker bleed / echo test for barge-in
                step = 3
                statusText = "Stay quiet while Jarvis speaks so we can calibrate barge-in echo rejection…"
                val speakJob = launch {
                    Voice.speak(ctx, "Calibrating acoustic echo rejection, sir. Please remain silent for a moment.", allowGemini = false, communicationMode = true)
                }
                echoDbs = VoiceCalibrator.recordLevels(ctx, 3800) { m, db -> meter = m; liveDb = db }
                speakJob.cancel()
                Voice.stop()

                val r = VoiceCalibLogic.compute(roomDbs, voiceDbs, echoDbs)
                result = r
                step = 4
                statusText = "Calibration complete. Tap APPLY to save and enable calibrated barge-in."
            } finally {
                runCatching { am?.mode = prevMode }
                meter = 0f
                running = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("VOICE CALIBRATION", color = Cyan, fontFamily = FontFamily.Monospace, fontSize = 18.sp, letterSpacing = 2.sp,
                modifier = Modifier.weight(1f))
            OutlinedButton(onClick = close) { Text("BACK") }
        }

        Hint("Calibrates Jarvis's on-device voice gate to your room noise (or YouTube Music), your speaking voice, and your phone's speaker echo. " +
            "This saves Live/Groq tokens by blocking silence and makes barge-in (interrupting Jarvis mid-sentence) reliable.")

        if (settings.calibDone) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).border(1.dp, Cyan.copy(alpha = 0.3f), RoundedCornerShape(10.dp)).padding(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("CURRENT PROFILE", color = Cyan, fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 2.sp)
                    Text("Room/music floor: ${"%.1f".format(settings.calibRoomDb)} dBFS  ·  Your voice: ${"%.1f".format(settings.calibVoiceDb)} dBFS", color = Color(0xFFDCEBF0), fontSize = 13.sp)
                    Text("Gate sensitivity: ${(settings.liveGateSensitivity * 100).roundToInt()}%  ·  Barge-in margin: +${"%.1f".format(settings.calibEchoExtraDb)} dB", color = Dim, fontSize = 12.sp)
                }
            }
        }

        // Live meter card
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel)
                .border(1.dp, Cyan.copy(alpha = if (running) 0.7f else 0.25f), RoundedCornerShape(12.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                when (step) {
                    1 -> "STEP 1 / 3 · MEASURING ROOM / MUSIC FLOOR"
                    2 -> "STEP 2 / 3 · MEASURING YOUR VOICE"
                    3 -> "STEP 3 / 3 · MEASURING SPEAKER ECHO"
                    4 -> "CALIBRATION READY"
                    else -> "READY TO CALIBRATE (~11 SECONDS)"
                },
                color = Cyan, fontFamily = FontFamily.Monospace, fontSize = 12.sp, letterSpacing = 1.sp
            )
            LinearProgressIndicator(
                progress = { meter },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                color = if (step == 2) Color(0xFF2FBF71) else Cyan,
                trackColor = Bg,
            )
            Text(
                if (running) "Input level: ${"%.1f".format(liveDb)} dBFS" else statusText.ifBlank { "Tap START CALIBRATION in your typical environment." },
                color = Color(0xFFDCEBF0), fontSize = 13.sp
            )
            if (running && statusText.isNotBlank()) {
                Text(statusText, color = Color(0xFFFFC48A), fontSize = 14.sp)
            }
        }

        result?.let { r ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel)
                    .border(1.dp, Color(0xFF2FBF71).copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("RECOMMENDED SETTINGS", color = Color(0xFF2FBF71), fontFamily = FontFamily.Monospace, fontSize = 12.sp, letterSpacing = 1.sp)
                Text("Room / music floor: ${"%.1f".format(r.roomFloorDb)} dBFS", color = Color(0xFFDCEBF0), fontSize = 13.sp)
                Text("Your voice level: ${"%.1f".format(r.voiceDb)} dBFS (SNR ${"%.1f".format(r.voiceDb - r.roomFloorDb)} dB)", color = Color(0xFFDCEBF0), fontSize = 13.sp)
                Text("Speaker bleed: ${"%.1f".format(r.echoBleedDb)} dBFS", color = Color(0xFFDCEBF0), fontSize = 13.sp)
                Text("Sensitivity: ${(r.sensitivity * 100).roundToInt()}%  ·  Barge-in extra margin: +${"%.1f".format(r.echoExtraDb)} dB", color = Cyan, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        settings.calibRoomDb = r.roomFloorDb.toFloat()
                        settings.calibVoiceDb = r.voiceDb.toFloat()
                        settings.calibEchoExtraDb = r.echoExtraDb.toFloat()
                        settings.liveGateSensitivity = r.sensitivity
                        settings.liveQuotaSaver = true
                        settings.hfBargeIn = true
                        settings.calibDone = true
                        Store.addMessage("note", "Voice calibrated: sensitivity ${(r.sensitivity * 100).roundToInt()}%, barge-in +${"%.1f".format(r.echoExtraDb)} dB.")
                        close()
                    }) { Text("APPLY & SAVE") }
                    OutlinedButton(onClick = { runCalibration() }) { Text("RETRY") }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!running) {
                Button(onClick = { runCalibration() }) { Text(if (result == null) "START CALIBRATION" else "RUN AGAIN") }
            } else {
                OutlinedButton(onClick = { job?.cancel(); Voice.stop(); running = false; step = 0 }) { Text("CANCEL") }
            }
            if (settings.calibDone && !running) {
                TextButton(onClick = {
                    settings.calibDone = false
                    settings.liveGateSensitivity = 0.5f
                    settings.calibEchoExtraDb = 10.0f
                    statusText = "Reset to default voice gate values."
                }) { Text("RESET DEFAULTS", color = Dim) }
            }
        }
    }
}
