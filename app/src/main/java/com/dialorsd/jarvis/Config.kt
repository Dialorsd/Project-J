package com.dialorsd.jarvis

import android.content.Context

/**
 * All model IDs and endpoints live here. Every model ID is also editable in Settings,
 * so a renamed model does not need a new build.
 */
object Defaults {
    // Gemini API (ai.google.dev). Text model and a second free-tier model used if the first is
    // over quota, overloaded or unknown.
    const val GEMINI_MODEL = "gemini-3.6-flash"
    const val GEMINI_FALLBACK_MODEL = "gemini-3.1-flash-lite"
    const val GEMINI_TTS_MODEL = "gemini-3.1-flash-tts-preview"
    const val GEMINI_TTS_FALLBACK_MODEL = "gemini-2.5-flash-preview-tts"
    const val GEMINI_TTS_VOICE = "Charon"
    const val TTS_STYLE = "calm, measured and dry, like an unflappable British butler"
    const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
    const val GEMINI_INTERACTIONS = "https://generativelanguage.googleapis.com/v1beta/interactions"

    // Google Search grounding is free (500 requests/day) only on Gemini 2.5 Flash / Flash-Lite,
    // so web lookups use a separate call with this model.
    const val SEARCH_MODEL = "gemini-2.5-flash"
    const val SEARCH_FALLBACK_MODEL = "gemini-2.5-flash-lite"

    // Groq built-in browser search (https://console.groq.com/docs/browser-search): free, about 1,000 requests/day.
    const val GROQ_SEARCH_MODEL = "openai/gpt-oss-120b"
    const val GROQ_SEARCH_FALLBACK_MODEL = "openai/gpt-oss-20b"
    /** A model the API refused for being closed to this key / lacking grounding is skipped for this long. */
    const val SEARCH_BLOCK_MS = 7L * 24 * 3600 * 1000

    const val NTFY_SERVER = "https://ntfy.sh"

    // Groq OpenAI-compatible chat completions (optional backup brain).
    const val GROQ_MODEL = "llama-3.3-70b-versatile"
    const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"

    // Groq voice mode (docs checked 2026-11-12: console.groq.com/docs/speech-to-text, /text-to-speech/orpheus, /rate-limits).
    // Whisper large v3 is more accurate than the turbo variant (10.3% vs 12% word error rate in Groq's table), and the
    // free limits are identical, so it is the default; turbo is the automatic backup.
    const val GROQ_BASE = "https://api.groq.com/openai/v1"
    const val GROQ_STT_MODEL = "whisper-large-v3"
    const val GROQ_STT_FALLBACK_MODEL = "whisper-large-v3-turbo"
    const val GROQ_TTS_MODEL = "canopylabs/orpheus-v1-english"
    /** Orpheus English male voices per the docs: austin, daniel, troy. */
    val GROQ_TTS_MALE_VOICES = listOf("daniel", "troy", "austin")
    const val GROQ_TTS_VOICE = "daniel"
    /** Fastest listed Groq chat model (1000 tokens/s, free: 30 req/min, 1K req/day, 8K tokens/min, 200K tokens/day). */
    const val GROQ_VOICE_MODEL = "openai/gpt-oss-20b"
    const val GROQ_TERMS_URL = "https://console.groq.com/playground?model=canopylabs%2Forpheus-v1-english"

    const val HISTORY_TURNS = 12
    const val HISTORY_TURNS_SAVER = 6
    const val LIVE_SAVER_TRIGGER_TOKENS = 8000
    const val LIVE_SAVER_TARGET_TOKENS = 3500

    // Gemini Live API (realtime voice). Both models are listed as free of charge on the free tier
    // (ai.google.dev/gemini-api/docs/pricing, checked 2026-11-12). 3.8 Live is the current default;
    // 3.1 Flash Live Preview is the documented "legacy preview" and is tried if the first is refused.
    const val LIVE_MODEL = "gemini-3.8-live"
    const val LIVE_FALLBACK_MODEL = "gemini-3.1-flash-live-preview"
    /**
     * Default rotation when a Live model reports quota exhaustion (pricing page, checked 2026-11-12: 3.8 Live,
     * 3.1 Flash Live Preview and 3.8 Live Extended Thinking are "Free of charge"; the 2.5 native-audio preview is
     * no longer listed and is tried last, skipped for good if Google says it is not available to new users).
     * 3.5 Live Translate / Transcribe Live are also free but are not conversation models.
     */
    val LIVE_MODELS = listOf(LIVE_MODEL, LIVE_FALLBACK_MODEL, "gemini-3.8-live-extended-thinking",
        "gemini-2.5-flash-native-audio-preview-12-2025")
    /**
     * Context window compression (ai.google.dev/gemini-api/docs/live-api/session-management): compress once the
     * context reaches this many tokens, down to LIVE_TARGET_TOKENS. Every turn re-reads the whole context, so a
     * small window keeps each turn cheap. Audio is roughly 25 tokens per second (inferred from the per-minute prices).
     */
    const val LIVE_TRIGGER_TOKENS = 12000
    const val LIVE_TARGET_TOKENS = 6000
    const val LIVE_WS ="wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    // Open-Meteo (free, no key, non-commercial use, CC BY 4.0 data).
    const val GEOCODE_URL = "https://geocoding-api.open-meteo.com/v1/search"
    const val FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
}

enum class SpeechLang(val label: String) { AUTO("AUTO"), EN("EN"), UK("UK") }

enum class VoiceMode(val label: String) { GEMINI("Gemini voice"), PHONE("Phone voice"), MUTED("Muted") }

/** What the conversation button starts (and what Live hands over to when its quota is spent). */
enum class MainMode(val label: String) {
    LIVE("Gemini Live"), GROQ("Groq voice mode (hands-free)"), PHONE("Phone hands-free")
}
/** When every Gemini Live model is out of quota. */
enum class SpentAction(val label: String) {
    GROQ("Groq voice loop (recommended)"), PHONE("Phone hands-free"), STOP("Stop")
}
/** How Groq voice mode hears you. */
enum class Hearing(val label: String) { WHISPER("Groq Whisper"), PHONE("Phone recognizer") }
/** Keep listening after the user answers a call from Jarvis. */
enum class AfterCall(val label: String) { ALWAYS("Always"), TASKS("Only for finished tasks"), NEVER("Never") }

/** Settings stored only in app-private SharedPreferences (never logged, never backed up). */
class Settings(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)

    var geminiKey: String
        get() = p.getString("gemini_key", "") ?: ""
        set(v) = p.edit().putString("gemini_key", v.trim()).apply()
    var groqKey: String
        get() = p.getString("groq_key", "") ?: ""
        set(v) = p.edit().putString("groq_key", v.trim()).apply()
    var model: String
        get() = p.getString("model", null)?.takeIf { it.isNotBlank() } ?: Defaults.GEMINI_MODEL
        set(v) = p.edit().putString("model", v.trim()).apply()
    var fallbackModel: String
        get() = p.getString("fallback_model", null) ?: Defaults.GEMINI_FALLBACK_MODEL
        set(v) = p.edit().putString("fallback_model", v.trim()).apply()
    var ttsModel: String
        get() = p.getString("tts_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.GEMINI_TTS_MODEL
        set(v) = p.edit().putString("tts_model", v.trim()).apply()
    var ttsVoice: String
        get() = p.getString("tts_voice", null)?.takeIf { it.isNotBlank() } ?: Defaults.GEMINI_TTS_VOICE
        set(v) = p.edit().putString("tts_voice", v.trim()).apply()
    var groqModel: String
        get() = p.getString("groq_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.GROQ_MODEL
        set(v) = p.edit().putString("groq_model", v.trim()).apply()
    var speechLang: SpeechLang
        get() = runCatching { SpeechLang.valueOf(p.getString("speech_lang", "AUTO")!!) }.getOrDefault(SpeechLang.AUTO)
        set(v) = p.edit().putString("speech_lang", v.name).apply()
    var voiceMode: VoiceMode
        get() = runCatching { VoiceMode.valueOf(p.getString("voice_mode", "GEMINI")!!) }.getOrDefault(VoiceMode.GEMINI)
        set(v) = p.edit().putString("voice_mode", v.name).apply()

    /** 0 = strictly professional, 1 = openly sarcastic. */
    var humour: Float
        get() = p.getFloat("humour", 0.4f)
        set(v) = p.edit().putFloat("humour", v.coerceIn(0f, 1f)).apply()

    var ttsStyle: String
        get() = p.getString("tts_style", null) ?: Defaults.TTS_STYLE
        set(v) = p.edit().putString("tts_style", v.trim()).apply()
    var webSearch: Boolean
        get() = p.getBoolean("web_search", true)
        set(v) = p.edit().putBoolean("web_search", v).apply()
    var searchModel: String
        get() = p.getString("search_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.SEARCH_MODEL
        set(v) = p.edit().putString("search_model", v.trim()).apply()

    var groqSearchModel: String
        get() = p.getString("groq_search_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.GROQ_SEARCH_MODEL
        set(v) = p.edit().putString("groq_search_model", v.trim()).apply()
    var groqSearchFallback: String
        get() = p.getString("groq_search_fallback", null) ?: Defaults.GROQ_SEARCH_FALLBACK_MODEL
        set(v) = p.edit().putString("groq_search_fallback", v.trim()).apply()

    // Search models the API refused ("no longer available to new users", no grounding on this tier...):
    // JSON {modelId: {"ts": millis, "why": text}}. Skipped for SEARCH_BLOCK_MS, then retried.
    private fun blockedAll(): org.json.JSONObject = runCatching { org.json.JSONObject(p.getString("search_blocked", "{}")!!) }
        .getOrDefault(org.json.JSONObject())
    /** Reason the model is currently skipped, or null if it should be tried. */
    fun searchBlockReason(model: String): String? {
        val o = blockedAll().optJSONObject(model) ?: return null
        if (System.currentTimeMillis() - o.optLong("ts") > Defaults.SEARCH_BLOCK_MS) return null
        return o.optString("why").ifBlank { "refused earlier" }
    }
    fun blockSearchModel(model: String, why: String) {
        val all = blockedAll()
        all.put(model, org.json.JSONObject().put("ts", System.currentTimeMillis()).put("why", why.take(160)))
        p.edit().putString("search_blocked", all.toString()).apply()
    }
    fun unblockSearchModel(model: String) {
        val all = blockedAll(); all.remove(model); p.edit().putString("search_blocked", all.toString()).apply()
    }
    fun clearBlockedSearchModels() { p.edit().remove("search_blocked").apply() }
    /** Last time each search provider answered (diagnostic display only). */
    fun searchLastOk(provider: String): Long = p.getLong("search_ok_$provider", 0L)
    fun markSearchOk(provider: String) { p.edit().putLong("search_ok_$provider", System.currentTimeMillis()).apply() }

    // PC link (ntfy)
    var pcLink: Boolean
        get() = p.getBoolean("pc_link", false)
        set(v) = p.edit().putBoolean("pc_link", v).apply()
    var ntfyServer: String
        get() = p.getString("ntfy_server", null)?.takeIf { it.isNotBlank() }?.trimEnd('/') ?: Defaults.NTFY_SERVER
        set(v) = p.edit().putString("ntfy_server", v.trim()).apply()
    var ntfyTopic: String
        get() = p.getString("ntfy_topic", null)?.takeIf { it.isNotBlank() } ?: newTopic().also { ntfyTopic = it }
        set(v) = p.edit().putString("ntfy_topic", v.trim()).apply()
    /** Unix seconds up to which PC messages have been received. */
    var ntfySince: Long
        get() = p.getLong("ntfy_since", 0L)
        set(v) = p.edit().putLong("ntfy_since", v).apply()
    var ntfySeen: String
        get() = p.getString("ntfy_seen", "") ?: ""
        set(v) = p.edit().putString("ntfy_seen", v).apply()

    // ---- v3: Live mode ----
    var liveModel: String
        get() = p.getString("live_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.LIVE_MODEL
        set(v) = p.edit().putString("live_model", v.trim()).apply()
    var liveFallbackModel: String
        get() = p.getString("live_fallback_model", null) ?: Defaults.LIVE_FALLBACK_MODEL
        set(v) = p.edit().putString("live_fallback_model", v.trim()).apply()
    /** Let him be interrupted while speaking (needs good echo cancellation on the loudspeaker). */
    var liveBargeIn: Boolean
        get() = p.getBoolean("live_barge_in", true)
        set(v) = p.edit().putBoolean("live_barge_in", v).apply()
    /** Google Search built into the Live model (otherwise the separate 2.5 Flash search helper is used). */
    var liveGrounding: Boolean
        get() = p.getBoolean("live_grounding", false)
        set(v) = p.edit().putBoolean("live_grounding", v).apply()

    // ---- v5: Live quota saving ----
    /** Only stream the microphone while he is speaking (on-device voice gate). */
    var liveQuotaSaver: Boolean
        get() = p.getBoolean("live_quota_saver", true)
        set(v) = p.edit().putBoolean("live_quota_saver", v).apply()
    /** Voice gate sensitivity 0..1. */
    var liveGateSensitivity: Float
        get() = p.getFloat("live_gate_sens", 0.5f)
        set(v) = p.edit().putFloat("live_gate_sens", v.coerceIn(0f, 1f)).apply()
    /** Minutes of silence before Live / hands-free ends itself. */
    var liveIdleMinutes: Int
        get() = p.getInt("live_idle_min", 3)
        set(v) = p.edit().putInt("live_idle_min", v.coerceIn(1, 60)).apply()
    /** The LIVE CONVERSATION button starts hands-free mode instead of Gemini Live. */
    var handsFreeDefault: Boolean
        get() = p.getBoolean("hands_free_default", false)
        set(v) = p.edit().putBoolean("hands_free_default", v).apply()
    /** Hands-free mode asks Groq first to save Gemini quota. */
    var handsFreePreferGroq: Boolean
        get() = p.getBoolean("hands_free_groq", true)
        set(v) = p.edit().putBoolean("hands_free_groq", v).apply()
    // ---- v6: Groq voice mode, spent-quota chain, after-call listening ----
    /** What the conversation button starts. Until chosen: the old hands-free switch (Groq voice mode if a Groq key is saved). */
    var mainMode: MainMode
        get() = p.getString("main_mode", null)?.let { runCatching { MainMode.valueOf(it) }.getOrNull() }
            ?: if (handsFreeDefault) (if (groqKey.isNotBlank()) MainMode.GROQ else MainMode.PHONE) else MainMode.LIVE
        set(v) = p.edit().putString("main_mode", v.name).putBoolean("hands_free_default", v != MainMode.LIVE).apply()
    var spentAction: SpentAction
        get() = runCatching { SpentAction.valueOf(p.getString("live_spent_action", "GROQ")!!) }.getOrDefault(SpentAction.GROQ)
        set(v) = p.edit().putString("live_spent_action", v.name).apply()
    /** Groq Whisper by default when a Groq key is saved; the phone recognizer otherwise (and as the fallback). */
    var hearing: Hearing
        get() = p.getString("hf_hearing", null)?.let { runCatching { Hearing.valueOf(it) }.getOrNull() }
            ?: if (groqKey.isNotBlank()) Hearing.WHISPER else Hearing.PHONE
        set(v) = p.edit().putString("hf_hearing", v.name).apply()
    var groqSttModel: String
        get() = p.getString("groq_stt_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.GROQ_STT_MODEL
        set(v) = p.edit().putString("groq_stt_model", v.trim()).apply()
    var groqTtsModel: String
        get() = p.getString("groq_tts_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.GROQ_TTS_MODEL
        set(v) = p.edit().putString("groq_tts_model", v.trim()).apply()
    var groqTtsVoice: String
        get() = p.getString("groq_tts_voice", null)?.takeIf { it.isNotBlank() } ?: Defaults.GROQ_TTS_VOICE
        set(v) = p.edit().putString("groq_tts_voice", v.trim().lowercase()).apply()
    /** Speak with Groq's English voice first in Groq voice mode. */
    var groqTtsOn: Boolean
        get() = p.getBoolean("groq_tts_on", true)
        set(v) = p.edit().putBoolean("groq_tts_on", v).apply()
    /** Chat model for the Groq voice loop (blank in the field = the default). */
    var groqVoiceModel: String
        get() = p.getString("groq_voice_model", null)?.takeIf { it.isNotBlank() } ?: Defaults.GROQ_VOICE_MODEL
        set(v) = p.edit().putString("groq_voice_model", v.trim()).apply()
    /** Let him be interrupted in Groq voice mode (on by default with communication-mode AEC + calibration). */
    var hfBargeIn: Boolean
        get() = p.getBoolean("hf_barge_in", true)
        set(v) = p.edit().putBoolean("hf_barge_in", v).apply()
    /** Set when Groq asked for a one-time acceptance of the TTS model's terms; shown in Settings. */
    var groqTtsTerms: String
        get() = p.getString("groq_tts_terms", "") ?: ""
        set(v) = p.edit().putString("groq_tts_terms", v.take(300)).apply()
    /** Today's Groq usage counters (JSON, see [GroqUsage]). */
    var groqUsage: String
        get() = p.getString("groq_usage", "{}") ?: "{}"
        set(v) = p.edit().putString("groq_usage", v).apply()
    var afterCall: AfterCall
        get() = runCatching { AfterCall.valueOf(p.getString("after_call", "TASKS")!!) }.getOrDefault(AfterCall.TASKS)
        set(v) = p.edit().putString("after_call", v.name).apply()
    /** Seconds of silence before a session that continues after a call ends itself. */
    var postCallIdleSec: Int
        get() = p.getInt("post_call_idle_sec", 30)
        set(v) = p.edit().putInt("post_call_idle_sec", v.coerceIn(10, 300)).apply()

    /** Mute the recognizer's start beep in hands-free mode. */
    var handsFreeQuietBeep: Boolean
        get() = p.getBoolean("hands_free_quiet_beep", true)
        set(v) = p.edit().putBoolean("hands_free_quiet_beep", v).apply()

    /** Ordered Live models. Until edited, built from the older two fields plus the documented free models. */
    var liveModels: List<String>
        get() = (p.getString("live_models", null)?.lines()
            ?: (listOf(liveModel, liveFallbackModel) + Defaults.LIVE_MODELS))
            .map { it.trim().removePrefix("models/") }.filter { it.isNotBlank() }.distinct()
        set(v) {
            val l = v.map { it.trim().removePrefix("models/") }.filter { it.isNotBlank() }.distinct()
            p.edit().putString("live_models", l.joinToString("\n"))
                .putString("live_model", l.getOrElse(0) { Defaults.LIVE_MODEL })
                .putString("live_fallback_model", l.getOrElse(1) { "" }).apply()
        }

    // Live models out of quota: JSON {model: {"until": ms, "why": text, "at": ms}}. until = Long.MAX_VALUE = until RETRY.
    private fun liveSkipped(): org.json.JSONObject = runCatching { org.json.JSONObject(p.getString("live_skip", "{}")!!) }
        .getOrDefault(org.json.JSONObject())
    /** Why the model is skipped right now, or null if it may be tried. */
    fun liveSkipReason(model: String): String? {
        val o = liveSkipped().optJSONObject(model) ?: return null
        if (System.currentTimeMillis() >= o.optLong("until")) return null
        return o.optString("why").ifBlank { "out of quota" }
    }
    fun liveSkipUntil(model: String): Long = liveSkipped().optJSONObject(model)?.optLong("until") ?: 0L
    fun skipLiveModel(model: String, why: String, until: Long) {
        val all = liveSkipped()
        all.put(model, org.json.JSONObject().put("until", until).put("why", why.take(200)).put("at", System.currentTimeMillis()))
        p.edit().putString("live_skip", all.toString()).apply()
    }
    fun unskipLiveModel(model: String) {
        val all = liveSkipped(); all.remove(model); p.edit().putString("live_skip", all.toString()).apply()
    }

    /** Today's Live usage (Pacific-time quota day): JSON, see [LiveUsage]. */
    var liveUsage: String
        get() = p.getString("live_usage", "{}") ?: "{}"
        set(v) = p.edit().putString("live_usage", v).apply()

    // ---- v3: morning call ----
    var morningOn: Boolean
        get() = p.getBoolean("morning_on", false)
        set(v) = p.edit().putBoolean("morning_on", v).apply()
    /** Minutes after midnight. */
    var morningTime: Int
        get() = p.getInt("morning_time", 7 * 60 + 30)
        set(v) = p.edit().putInt("morning_time", v.coerceIn(0, 24 * 60 - 1)).apply()
    /** Bit 0 = Monday ... bit 6 = Sunday. Default Monday-Friday. */
    var morningDays: Int
        get() = p.getInt("morning_days", 0b0011111)
        set(v) = p.edit().putInt("morning_days", v and 0x7F).apply()
    var city: String
        get() = p.getString("city", "") ?: ""
        set(v) = p.edit().putString("city", v.trim()).apply()
    /** "lat,lon,Resolved name" from the geocoder, or empty. */
    var cityGeo: String
        get() = p.getString("city_geo", "") ?: ""
        set(v) = p.edit().putString("city_geo", v).apply()
    var lastMorningAt: Long
        get() = p.getLong("last_morning_at", 0L)
        set(v) = p.edit().putLong("last_morning_at", v).apply()

    // ---- v3: nagging reminders ----
    var nagOn: Boolean
        get() = p.getBoolean("nag_on", true)
        set(v) = p.edit().putBoolean("nag_on", v).apply()
    var nagMinutes: Int
        get() = p.getInt("nag_minutes", 10)
        set(v) = p.edit().putInt("nag_minutes", v.coerceIn(1, 120)).apply()
    var nagTimes: Int
        get() = p.getInt("nag_times", 3)
        set(v) = p.edit().putInt("nag_times", v.coerceIn(1, 10)).apply()

    // ---- v3: proactive remarks ----
    var eventAlerts: Boolean
        get() = p.getBoolean("event_alerts", true)
        set(v) = p.edit().putBoolean("event_alerts", v).apply()
    var eventMinutes: Int
        get() = p.getInt("event_minutes", 15)
        set(v) = p.edit().putInt("event_minutes", v.coerceIn(1, 180)).apply()
    var eventSpeak: Boolean
        get() = p.getBoolean("event_speak", false)
        set(v) = p.edit().putBoolean("event_speak", v).apply()
    var eventNotified: String
        get() = p.getString("event_notified", "") ?: ""
        set(v) = p.edit().putString("event_notified", v).apply()
    var batteryAlerts: Boolean
        get() = p.getBoolean("battery_alerts", false)
        set(v) = p.edit().putBoolean("battery_alerts", v).apply()
    var batteryLevel: Int
        get() = p.getInt("battery_level", 15)
        set(v) = p.edit().putInt("battery_level", v.coerceIn(5, 50)).apply()
    var batteryWarned: Boolean
        get() = p.getBoolean("battery_warned", false)
        set(v) = p.edit().putBoolean("battery_warned", v).apply()

    var askedNotifications: Boolean
        get() = p.getBoolean("asked_notif", false)
        set(v) = p.edit().putBoolean("asked_notif", v).apply()

    // ---- v4: reading notifications (nothing is shared until the user ticks apps) ----
    /** Comma-separated package names whose notification text Jarvis may keep and read on request. */
    var notifAllowed: Set<String>
        get() = (p.getString("notif_allowed", "") ?: "").split(',').filter { it.isNotBlank() }.toSet()
        set(v) = p.edit().putString("notif_allowed", v.joinToString(",")).apply()
    /** Say new notifications from allowed apps aloud while Live mode runs (off by default). */
    var notifAnnounce: Boolean
        get() = p.getBoolean("notif_announce", false)
        set(v) = p.edit().putBoolean("notif_announce", v).apply()

    // ---- v4: watchers ----
    var watchWifiOnly: Boolean
        get() = p.getBoolean("watch_wifi_only", false)
        set(v) = p.edit().putBoolean("watch_wifi_only", v).apply()

    // ---- v4: PC remote (phone -> PC commands, HMAC-signed) ----
    /** Shared HMAC secret (base64url, 32 random bytes). Empty = not paired. */
    var pcSecret: String
        get() = p.getString("pc_secret", "") ?: ""
        set(v) = p.edit().putString("pc_secret", v).apply()
    /** Separate ntfy topic the PC listens on for commands. */
    var pcCmdTopic: String
        get() = p.getString("pc_cmd_topic", "") ?: ""
        set(v) = p.edit().putString("pc_cmd_topic", v).apply()
    /** Nonces of PC replies already handled (replay protection), comma-separated. */
    var pcReplySeen: String
        get() = p.getString("pc_reply_seen", "") ?: ""
        set(v) = p.edit().putString("pc_reply_seen", v).apply()

    // ---- v4: interpreter ----
    var interpA: String
        get() = p.getString("interp_a", "uk") ?: "uk"
        set(v) = p.edit().putString("interp_a", v).apply()
    var interpB: String
        get() = p.getString("interp_b", "en") ?: "en"
        set(v) = p.edit().putString("interp_b", v).apply()

    // ---- v4: daily wrap-up ----
    var wrapOn: Boolean
        get() = p.getBoolean("wrap_on", false)
        set(v) = p.edit().putBoolean("wrap_on", v).apply()
    /** Minutes after midnight. */
    var wrapTime: Int
        get() = p.getInt("wrap_time", 21 * 60)
        set(v) = p.edit().putInt("wrap_time", v.coerceIn(0, 24 * 60 - 1)).apply()
    /** Ring (call) instead of only posting a notification. */
    var wrapCall: Boolean
        get() = p.getBoolean("wrap_call", false)
        set(v) = p.edit().putBoolean("wrap_call", v).apply()

    // ---- v5 modernization: voice calibration, wake word, token saver, local router, weekly coaching ----
    var calibDone: Boolean
        get() = p.getBoolean("calib_done", false)
        set(v) = p.edit().putBoolean("calib_done", v).apply()
    var calibRoomDb: Float
        get() = p.getFloat("calib_room_db", -60f)
        set(v) = p.edit().putFloat("calib_room_db", v).apply()
    var calibVoiceDb: Float
        get() = p.getFloat("calib_voice_db", -24f)
        set(v) = p.edit().putFloat("calib_voice_db", v).apply()
    var calibEchoExtraDb: Float
        get() = p.getFloat("calib_echo_extra_db", 10f)
        set(v) = p.edit().putFloat("calib_echo_extra_db", v.coerceIn(4f, 20f)).apply()
    var wakeWordOn: Boolean
        get() = p.getBoolean("wake_word_on", false)
        set(v) = p.edit().putBoolean("wake_word_on", v).apply()
    var tokenSaver: Boolean
        get() = p.getBoolean("token_saver", true)
        set(v) = p.edit().putBoolean("token_saver", v).apply()
    var localRouterOn: Boolean
        get() = p.getBoolean("local_router_on", true)
        set(v) = p.edit().putBoolean("local_router_on", v).apply()
    var weeklyCoachOn: Boolean
        get() = p.getBoolean("weekly_coach_on", true)
        set(v) = p.edit().putBoolean("weekly_coach_on", v).apply()
    /** Minutes after midnight on Sunday (default 20:00). */
    var weeklyCoachTime: Int
        get() = p.getInt("weekly_coach_time", 20 * 60)
        set(v) = p.edit().putInt("weekly_coach_time", v.coerceIn(0, 24 * 60 - 1)).apply()
    var weeklyCoachCall: Boolean
        get() = p.getBoolean("weekly_coach_call", false)
        set(v) = p.edit().putBoolean("weekly_coach_call", v).apply()
}

fun newTopic(): String {
    val chars = "abcdefghijkmnpqrstuvwxyz23456789"
    val rnd = java.security.SecureRandom()
    return "jarvis-" + (1..24).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
}

fun hasCyrillic(s: String): Boolean = s.any { it in 'Ѐ'..'ӿ' }
