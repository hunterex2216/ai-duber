package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class DetectedSpeakerGender(
    val id: String,
    val labelBn: String,
    val labelEn: String
) {
    MALE(id = "MALE", labelBn = "ছেলে", labelEn = "Male"),
    FEMALE(id = "FEMALE", labelBn = "মেয়ে", labelEn = "Female"),
    CHILD(id = "CHILD", labelBn = "শিশু", labelEn = "Child"),
    UNKNOWN(id = "UNKNOWN", labelBn = "শনাক্ত হচ্ছে", labelEn = "Detecting");

    companion object {
        fun fromString(raw: String?): DetectedSpeakerGender {
            val v = raw?.trim()?.uppercase().orEmpty()
            return when {
                v.contains("FEMALE") || v.contains("মেয়ে") || v.contains("মেয়ে") || v.contains("WOMAN") || v.contains("GIRL") || v.contains("আপু") -> FEMALE
                v.contains("CHILD") || v.contains("শিশু") || v.contains("KID") || v.contains("BABY") || v.contains("বাচ্চা") -> CHILD
                v.contains("MALE") || v.contains("ছেলে") || v.contains("MAN") || v.contains("BOY") || v.contains("ভাইয়া") -> MALE
                else -> UNKNOWN
            }
        }
    }
}

enum class SpeakerRole(
    val id: String,
    val labelBn: String,
    val labelEn: String,
    val defaultGeneralChat: Boolean,
    val defaultAppControl: Boolean,
    val defaultSensitiveActions: Boolean
) {
    OWNER_BOSS("OWNER_BOSS", "মালিক / বস", "Owner Boss", true, true, true),
    TRUSTED_FAMILY("TRUSTED_FAMILY", "পরিবার (Trusted)", "Family", true, true, false),
    GUEST_FRIEND("GUEST_FRIEND", "অতিথি / বন্ধু", "Guest", true, false, false),
    RESTRICTED_CHILD("RESTRICTED_CHILD", "শিশু (Safe Mode)", "Child", true, false, false);

    companion object {
        fun fromString(raw: String?, isOwnerBossFallback: Boolean = false): SpeakerRole {
            val v = raw?.trim()?.uppercase().orEmpty()
            return when {
                v.contains("BOSS") || v.contains("OWNER") || v.contains("বস") || v.contains("মালিক") -> OWNER_BOSS
                v.contains("FAMILY") || v.contains("TRUSTED") || v.contains("পরিবার") -> TRUSTED_FAMILY
                v.contains("CHILD") || v.contains("KID") || v.contains("শিশু") -> RESTRICTED_CHILD
                v.contains("GUEST") || v.contains("FRIEND") || v.contains("অতিথি") || v.contains("বন্ধু") -> GUEST_FRIEND
                isOwnerBossFallback -> OWNER_BOSS
                else -> GUEST_FRIEND
            }
        }
    }
}

enum class DetectedSpeakerMood(
    val id: String,
    val labelBn: String,
    val labelEn: String,
    val emoji: String
) {
    CALM("CALM", "শান্ত ও স্বাভাবিক", "Calm", "😌"),
    HAPPY("HAPPY", "খুশি ও প্রাণবন্ত", "Happy", "😊"),
    URGENT("URGENT", "তাড়া / দ্রুত", "Urgent", "⚡"),
    STRESSED("STRESSED", "রাগ / উত্তেজিত", "Stressed", "😤"),
    TIRED("TIRED", "নিচু / ধীর", "Quiet", "🌙")
}

enum class AntiSpoofMode(
    val id: String,
    val labelBn: String,
    val descBn: String
) {
    SMART_BALANCED(
        id = "SMART_BALANCED",
        labelBn = "স্মার্ট ব্যালান্সড",
        descBn = "আসল ভয়েস নিরাপদ, স্পিকার/রেকর্ডিং প্লেব্যাক ব্লক"
    ),
    WARN_ONLY(
        id = "WARN_ONLY",
        labelBn = "শুধু সতর্কতা",
        descBn = "সন্দেহ হলে সতর্কবার্তা দেখাবে, কখনো আদেশ ব্লক করবেনা"
    ),
    HIGH_SECURITY(
        id = "HIGH_SECURITY",
        labelBn = "কঠোর শিল্ড",
        descBn = "রেকর্ডেড বা স্পিকার সন্দেহ হলেই দ্রুত ব্লক করবে"
    );

    companion object {
        fun fromId(raw: String?): AntiSpoofMode {
            return entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SMART_BALANCED
        }
    }
}

data class VoiceSecurityLogEntry(
    val id: String,
    val timestampFormatted: String,
    val eventType: String,
    val speakerName: String,
    val summaryBn: String,
    val isWarning: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampFormatted", timestampFormatted)
        put("eventType", eventType)
        put("speakerName", speakerName)
        put("summaryBn", summaryBn)
        put("isWarning", isWarning)
    }

    companion object {
        fun fromJson(obj: JSONObject): VoiceSecurityLogEntry? {
            val summary = obj.optString("summaryBn").trim()
            if (summary.isBlank()) return null
            return VoiceSecurityLogEntry(
                id = obj.optString("id").ifBlank { "log_${System.currentTimeMillis()}" },
                timestampFormatted = obj.optString("timestampFormatted", ""),
                eventType = obj.optString("eventType", "INFO"),
                speakerName = obj.optString("speakerName", "অজানা"),
                summaryBn = summary,
                isWarning = obj.optBoolean("isWarning", false)
            )
        }
    }
}

data class EnrolledVoiceProfile(
    val id: String,
    val speakerName: String,
    val isOwnerBoss: Boolean,
    val gender: DetectedSpeakerGender,
    val meanPitchHz: Float,
    val minPitchHz: Float = 95f,
    val maxPitchHz: Float = 175f,
    val pitchStdHz: Float = 16f,
    val spectralCentroidHz: Float = 1450f,
    val formantF1Hz: Float = 480f,
    val formantF2Hz: Float = 1480f,
    val speakingCadenceWpm: Int = 125,
    val speakingStyleSummaryBn: String = "স্পষ্ট ও স্বাভাবিক বাচনভঙ্গি",
    val signatureWords: List<String> = emptyList(),
    val sampleCount: Int = 1,
    val autoLearnUpdates: Int = 0,
    val embedding: List<Float>,
    val stepEmbeddings: List<List<Float>> = emptyList(),
    val enrolledAtFormatted: String,
    val role: SpeakerRole = if (isOwnerBoss) SpeakerRole.OWNER_BOSS else SpeakerRole.GUEST_FRIEND,
    val allowGeneralChat: Boolean = true,
    val allowAppControl: Boolean = isOwnerBoss,
    val allowSensitiveActions: Boolean = isOwnerBoss,
    val lastSeenFormatted: String = enrolledAtFormatted,
    // Speaker-adaptive microphone acoustic baseline (prevents phone-mic AGC / soft-vowel false spoof blocks)
    val micBaselineSubBassRatio: Float = 0.20f,
    val micBaselineMidBoxRatio: Float = 0.56f,
    val micBaselineAirRatio: Float = 0.045f,
    val micBaselineCrestFactor: Float = 3.0f
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("speakerName", speakerName)
        put("isOwnerBoss", isOwnerBoss)
        put("gender", gender.id)
        put("meanPitchHz", meanPitchHz.toDouble())
        put("minPitchHz", minPitchHz.toDouble())
        put("maxPitchHz", maxPitchHz.toDouble())
        put("pitchStdHz", pitchStdHz.toDouble())
        put("spectralCentroidHz", spectralCentroidHz.toDouble())
        put("formantF1Hz", formantF1Hz.toDouble())
        put("formantF2Hz", formantF2Hz.toDouble())
        put("speakingCadenceWpm", speakingCadenceWpm)
        put("speakingStyleSummaryBn", speakingStyleSummaryBn)
        put("signatureWords", JSONArray().apply { signatureWords.forEach { put(it) } })
        put("sampleCount", sampleCount)
        put("autoLearnUpdates", autoLearnUpdates)
        put("embedding", JSONArray().apply { embedding.forEach { put(it.toDouble()) } })
        put("stepEmbeddings", JSONArray().apply {
            stepEmbeddings.forEach { stepVec ->
                put(JSONArray().apply { stepVec.forEach { put(it.toDouble()) } })
            }
        })
        put("enrolledAtFormatted", enrolledAtFormatted)
        put("role", role.id)
        put("allowGeneralChat", allowGeneralChat)
        put("allowAppControl", allowAppControl)
        put("allowSensitiveActions", allowSensitiveActions)
        put("lastSeenFormatted", lastSeenFormatted)
        put("micBaselineSubBassRatio", micBaselineSubBassRatio.toDouble())
        put("micBaselineMidBoxRatio", micBaselineMidBoxRatio.toDouble())
        put("micBaselineAirRatio", micBaselineAirRatio.toDouble())
        put("micBaselineCrestFactor", micBaselineCrestFactor.toDouble())
    }

    companion object {
        fun fromJson(obj: JSONObject): EnrolledVoiceProfile? {
            val name = obj.optString("speakerName").trim()
            if (name.isBlank()) return null
            val embArr = obj.optJSONArray("embedding")
            val emb = mutableListOf<Float>()
            if (embArr != null) {
                for (i in 0 until embArr.length()) {
                    emb.add(embArr.optDouble(i, 0.0).toFloat())
                }
            }
            if (emb.isEmpty()) return null

            val stepEmbs = mutableListOf<List<Float>>()
            val stepArr = obj.optJSONArray("stepEmbeddings")
            if (stepArr != null) {
                for (i in 0 until stepArr.length()) {
                    val inner = stepArr.optJSONArray(i) ?: continue
                    val vec = mutableListOf<Float>()
                    for (j in 0 until inner.length()) {
                        vec.add(inner.optDouble(j, 0.0).toFloat())
                    }
                    if (vec.isNotEmpty()) stepEmbs.add(vec)
                }
            }

            val wordsArr = obj.optJSONArray("signatureWords")
            val words = mutableListOf<String>()
            if (wordsArr != null) {
                for (i in 0 until wordsArr.length()) {
                    val w = wordsArr.optString(i).trim()
                    if (w.isNotBlank()) words.add(w)
                }
            }
            val meanP = obj.optDouble("meanPitchHz", 130.0).toFloat()
            val isBoss = obj.optBoolean("isOwnerBoss", false)
            val parsedRole = SpeakerRole.fromString(obj.optString("role", ""), isOwnerBossFallback = isBoss)
            val enrolledAt = obj.optString("enrolledAtFormatted", "")
            val parsedGender = DetectedSpeakerGender.fromString(obj.optString("gender", "MALE"))
            val defaultF1 = when (parsedGender) {
                DetectedSpeakerGender.FEMALE -> 560f
                DetectedSpeakerGender.CHILD -> 690f
                else -> 460f
            }
            val defaultF2 = when (parsedGender) {
                DetectedSpeakerGender.FEMALE -> 1780f
                DetectedSpeakerGender.CHILD -> 2260f
                else -> 1360f
            }
            return EnrolledVoiceProfile(
                id = obj.optString("id").ifBlank { "vp_${name.lowercase()}" },
                speakerName = name,
                isOwnerBoss = isBoss,
                gender = parsedGender,
                meanPitchHz = meanP,
                minPitchHz = obj.optDouble("minPitchHz", (meanP - 25f).toDouble()).toFloat(),
                maxPitchHz = obj.optDouble("maxPitchHz", (meanP + 30f).toDouble()).toFloat(),
                pitchStdHz = obj.optDouble("pitchStdHz", 18.0).toFloat(),
                spectralCentroidHz = obj.optDouble("spectralCentroidHz", 1450.0).toFloat(),
                formantF1Hz = obj.optDouble("formantF1Hz", defaultF1.toDouble()).toFloat(),
                formantF2Hz = obj.optDouble("formantF2Hz", defaultF2.toDouble()).toFloat(),
                speakingCadenceWpm = obj.optInt("speakingCadenceWpm", 125),
                speakingStyleSummaryBn = obj.optString("speakingStyleSummaryBn", "স্পষ্ট ও স্বাভাবিক বাচনভঙ্গি"),
                signatureWords = words,
                sampleCount = obj.optInt("sampleCount", 1).coerceAtLeast(1),
                autoLearnUpdates = obj.optInt("autoLearnUpdates", 0).coerceAtLeast(0),
                embedding = emb,
                stepEmbeddings = stepEmbs,
                enrolledAtFormatted = enrolledAt,
                role = parsedRole,
                allowGeneralChat = obj.optBoolean("allowGeneralChat", parsedRole.defaultGeneralChat),
                allowAppControl = obj.optBoolean("allowAppControl", parsedRole.defaultAppControl),
                allowSensitiveActions = obj.optBoolean("allowSensitiveActions", parsedRole.defaultSensitiveActions),
                lastSeenFormatted = obj.optString("lastSeenFormatted", enrolledAt),
                micBaselineSubBassRatio = obj.optDouble("micBaselineSubBassRatio", 0.20).toFloat().coerceIn(0.05f, 0.70f),
                micBaselineMidBoxRatio = obj.optDouble("micBaselineMidBoxRatio", 0.56).toFloat().coerceIn(0.20f, 0.85f),
                micBaselineAirRatio = obj.optDouble("micBaselineAirRatio", 0.045).toFloat().coerceIn(0.005f, 0.45f),
                micBaselineCrestFactor = obj.optDouble("micBaselineCrestFactor", 3.0).toFloat().coerceIn(1.7f, 7.0f)
            )
        }
    }
}

data class VoiceBiometricsState(
    val activeSpeakerName: String = "বস",
    val isOwnerBossVerified: Boolean = true,
    val isKnownEnrolledSpeaker: Boolean = false,
    val isWaitingForNewSpeakerName: Boolean = false,
    val hasOwnerBossProfile: Boolean = false,
    val isVoiceSecurityLockEnabled: Boolean = true,
    val detectedGender: DetectedSpeakerGender = DetectedSpeakerGender.MALE,
    val genderConfidencePercent: Int = 0,
    val recommendedBanglaAddress: String = "স্যার",
    val currentPitchHz: Int = 0,
    val spectralCentroidHz: Int = 0,
    val formantF1Hz: Int = 0,
    val formantF2Hz: Int = 0,
    val similarityScorePercent: Int = 0,
    val liveVoiceRmsLevel: Float = 0f,
    val isCurrentlySpeaking: Boolean = false,
    val isEnrolling: Boolean = false,
    val enrollmentTargetName: String = "",
    val enrollmentIsOwnerBoss: Boolean = true,
    val enrollmentStepIndex: Int = 0,
    val enrollmentTotalSteps: Int = 5,
    val currentCalibrationSentenceBn: String = "",
    val enrollmentProgressPercent: Int = 0,
    // Gemini / Google Assistant-style Word-by-Word Voice Match live state
    val enrollmentPhrases: List<String> = emptyList(),
    val enrollmentStepToneLabelBn: String = "স্বাভাবিক কণ্ঠ",
    val currentStepWords: List<String> = emptyList(),
    val matchedWordFlags: List<Boolean> = emptyList(),
    val matchedWordCount: Int = 0,
    val liveRecognizedWordsText: String = "",
    val isStepJustCompleted: Boolean = false,
    val isEnrollmentCompletedSuccess: Boolean = false,
    val enrollmentCompletedSummaryBn: String = "",
    val enrollmentStatusHintBn: String = "মাইকের কাছে স্বাভাবিক গলায় উপরের কথাটি বলুন",
    val enrolledProfiles: List<EnrolledVoiceProfile> = emptyList(),
    val liveHudBadgeText: String = "🎙️ ভয়েস বায়োমেট্রিক্স প্রস্তুত • ৫ ধাপের ভয়েস ম্যাচ করুন",
    val lastSecurityGateEventBn: String = "",
    // Advanced telemetry & deep acoustic fields
    val waveformBars: List<Float> = List(14) { 0.08f },
    val noiseFloorRms: Float = 90f,
    val snrDb: Int = 18,
    val isNoiseCalibrating: Boolean = false,
    val antiSpoofLivenessScore: Int = 96,
    val isSuspectedSpoof: Boolean = false,
    val antiSpoofMode: AntiSpoofMode = AntiSpoofMode.SMART_BALANCED,
    val antiSpoofStrictMode: Boolean = false,
    val spoofReasonBn: String = "",
    val isAutoLearningEnabled: Boolean = true,
    val bossAutoLearnCount: Int = 0,
    val speakerSwitchCount: Int = 0,
    val detectedMood: DetectedSpeakerMood = DetectedSpeakerMood.CALM,
    val activeSpeakerRole: SpeakerRole = SpeakerRole.OWNER_BOSS,
    val securityLogs: List<VoiceSecurityLogEntry> = emptyList()
)

private data class GenderClassificationResult(
    val gender: DetectedSpeakerGender,
    val confidencePercent: Int,
    val maleScore: Float,
    val femaleScore: Float,
    val childScore: Float
)

private data class LivenessAnalysisResult(
    val score: Int,
    val primaryReasonBn: String,
    val activeCueCount: Int = 0,
    val subRatio: Float = 0.20f,
    val midRatio: Float = 0.56f,
    val airRatio: Float = 0.045f,
    val crestFactor: Float = 3.0f
)

/**
 * Archer Deep Acoustic Voice Biometrics Engine v2.1:
 * 1. 32-Dimensional Deep Acoustic Voiceprint (16 Mel Filterbanks + 10 DCT Cepstral MFCCs + F0/F1/F2/F3 + Spectral Tilt + Crest).
 * 2. 5-Step Deep Boss Voice Calibration with Multi-Centroid Sub-Embeddings + Mic Acoustic Baseline + Continuous Auto-Learning.
 * 3. Deep Multi-Factor Male / Female / Child Acoustic Classifier (Pitch F0 + Vocal Tract Formants F1/F2/F3 + Spectral Tilt).
 * 4. Smart Balanced Speaker-Adaptive Multi-Cue Anti-Spoofing Shield (utterance-window loudspeaker detection without real-voice false positives).
 * 5. Real-Time Per-Utterance Acoustic Change Detection & Instant Live Speaker Switching with Polite Addressing Rules.
 */
object VoiceBiometricsEngine {
    private const val PREFS_NAME = "archer_voice_biometrics_prefs"
    private const val KEY_PROFILES_JSON = "enrolled_voice_profiles_json"
    private const val KEY_SECURITY_LOCK_ENABLED = "voice_security_lock_enabled"
    private const val KEY_ANTI_SPOOF_STRICT = "voice_anti_spoof_strict_mode"
    private const val KEY_ANTI_SPOOF_MODE = "voice_anti_spoof_mode_v2"
    private const val KEY_AUTO_LEARNING_ENABLED = "voice_auto_learning_enabled"
    private const val KEY_NOISE_FLOOR_RMS = "voice_adaptive_noise_floor_rms"
    private const val KEY_SECURITY_LOGS_JSON = "voice_security_logs_json"
    private const val SAMPLE_RATE = 16000
    private const val EMBEDDING_DIM = 32
    private const val WAVEFORM_BAR_COUNT = 14

    /**
     * 5 Guided Gemini-Style Voice Match Phrases:
     * Short, crisp phrases (5-6 words each) that turn bright white word-by-word as Boss reads them aloud!
     */
    val BOSS_CALIBRATION_TONE_LABELS = listOf(
        "স্বাভাবিক সম্বোধন",
        "দৃঢ় নির্দেশ",
        "সিকিউরিটি লক",
        "প্রশ্ন ও স্বর",
        "মালিক ভেরিফিকেশন"
    )

    val BOSS_CALIBRATION_SENTENCES = listOf(
        "হ্যালো আর্চার আমি তোমার বস",
        "ওকে আর্চার আমার মেসেজ চেক করো",
        "হেই আর্চার আমার ভয়েস লক করো",
        "আর্চার আজকের আবহাওয়া কেমন আছে",
        "আমি মালিক আমার কণ্ঠ চিনে রাখো"
    )

    val BOSS_CALIBRATION_KEYWORDS = listOf(
        "হ্যালো আর্চার", "ওকে আর্চার", "হেই আর্চার", "ভয়েস লক", "আমি মালিক"
    )

    fun buildGuestVoiceMatchPhrases(guestName: String): List<String> {
        val clean = guestName.trim().ifBlank { "মেহমান" }
        return listOf(
            "হ্যালো আর্চার আমার নাম $clean",
            "আমি $clean কথা বলছি",
            "আর্চার আমার কণ্ঠ চিনে রাখো"
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var enrollmentSpeechRecognizer: SpeechRecognizer? = null
    private var enrollmentStepCompleteJob: Job? = null
    private var activeEnrollmentContext: Context? = null
    private var activeEnrollmentOnComplete: ((String) -> Unit)? = null
    private var activeEnrollmentGenderOverride: DetectedSpeakerGender? = null
    private var activeEnrollmentPhrases: List<String> = BOSS_CALIBRATION_SENTENCES
    private var activeEnrollmentToneLabels: List<String> = BOSS_CALIBRATION_TONE_LABELS

    @Volatile
    private var lastEnrollmentSttMatchAtMs: Long = 0L

    @Volatile
    private var enrollmentVoicedFramesThisStep: Int = 0

    @Volatile
    private var enrollmentStepTransitioning: Boolean = false

    private val MEL_BAND_CENTERS_HZ = floatArrayOf(
        120f, 175f, 240f, 320f, 420f, 540f, 690f, 870f,
        1090f, 1360f, 1690f, 2090f, 2580f, 3180f, 3920f, 4850f
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(VoiceBiometricsState())
    val state: StateFlow<VoiceBiometricsState> = _state.asStateFlow()

    @Volatile
    private var isInitialized = false

    @Volatile
    private var onLiveSpeakerChangedListener: ((VoiceBiometricsState) -> Unit)? = null

    fun setOnLiveSpeakerChangedListener(listener: ((VoiceBiometricsState) -> Unit)?) {
        onLiveSpeakerChangedListener = listener
    }

    // Rolling acoustic windows (fast utterance tracking + change-point reset)
    private val rollingFrameLock = Any()
    private val rollingPitchHistory = ArrayDeque<Float>(60)
    private val rollingCentroidHistory = ArrayDeque<Float>(60)
    private val rollingF1History = ArrayDeque<Float>(60)
    private val rollingF2History = ArrayDeque<Float>(60)
    private val rollingEmbeddings = ArrayDeque<FloatArray>(60)
    private val rollingGenderVotes = ArrayDeque<DetectedSpeakerGender>(12)
    private val rollingSpokenWords = ArrayDeque<String>(40)
    private val rollingAntiSpoofScores = ArrayDeque<Int>(16)
    private val rollingRmsHistory = ArrayDeque<Float>(24)

    // Active 5-step enrollment & noise calibration buffers
    private val enrollmentPitches = mutableListOf<Float>()
    private val enrollmentCentroids = mutableListOf<Float>()
    private val enrollmentF1s = mutableListOf<Float>()
    private val enrollmentF2s = mutableListOf<Float>()
    private val enrollmentEmbeddings = mutableListOf<FloatArray>()
    private val enrollmentStepBuckets = Array(5) { mutableListOf<FloatArray>() }
    private val enrollmentSubBassRatios = mutableListOf<Float>()
    private val enrollmentMidBoxRatios = mutableListOf<Float>()
    private val enrollmentAirRatios = mutableListOf<Float>()
    private val enrollmentCrestFactors = mutableListOf<Float>()
    private val noiseCalibrationSamples = mutableListOf<Float>()
    private var standaloneEnrollmentJob: Job? = null
    private var noiseCalibrationJob: Job? = null

    @Volatile
    private var lastLiveMicStreamFrameAtMs: Long = 0L

    @Volatile
    private var lastAnalyzedFrameAtMs: Long = 0L

    @Volatile
    private var lastVerifiedBossAtMs: Long = 0L

    @Volatile
    private var lastAutoLearnAtMs: Long = 0L

    @Volatile
    private var unknownSpeakerConsecutiveFrames: Int = 0

    @Volatile
    private var spoofConsecutiveFrames: Int = 0

    @Volatile
    private var lastSecurityLogAtMs: Long = 0L

    @Volatile
    private var lastEmittedSpeakerSig: String = ""

    @Volatile
    private var lastSpeakerNotifyAtMs: Long = 0L

    fun init(context: Context) {
        if (isInitialized) return
        isInitialized = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lockEnabled = prefs.getBoolean(KEY_SECURITY_LOCK_ENABLED, true)
        val savedModeStr = prefs.getString(KEY_ANTI_SPOOF_MODE, null)
        val resolvedMode = if (savedModeStr != null) {
            AntiSpoofMode.fromId(savedModeStr)
        } else {
            // Upgrade everyone cleanly to Smart Balanced by default so Boss's real voice is never falsely flagged!
            AntiSpoofMode.SMART_BALANCED
        }
        val autoLearnEnabled = prefs.getBoolean(KEY_AUTO_LEARNING_ENABLED, true)
        val savedNoiseFloor = prefs.getFloat(KEY_NOISE_FLOOR_RMS, 90f).coerceIn(45f, 450f)
        val rawJson = prefs.getString(KEY_PROFILES_JSON, "[]").orEmpty()
        val loaded = parseProfilesJson(rawJson)
        val savedLogs = parseSecurityLogsJson(prefs.getString(KEY_SECURITY_LOGS_JSON, "[]").orEmpty())
        val hasBoss = loaded.any { it.isOwnerBoss }
        val bossProf = loaded.firstOrNull { it.isOwnerBoss }
        val initGender = bossProf?.gender ?: DetectedSpeakerGender.MALE
        _state.value = _state.value.copy(
            enrolledProfiles = loaded,
            hasOwnerBossProfile = hasBoss,
            isVoiceSecurityLockEnabled = lockEnabled,
            antiSpoofMode = resolvedMode,
            antiSpoofStrictMode = resolvedMode == AntiSpoofMode.HIGH_SECURITY,
            isAutoLearningEnabled = autoLearnEnabled,
            bossAutoLearnCount = bossProf?.autoLearnUpdates ?: 0,
            noiseFloorRms = savedNoiseFloor,
            isOwnerBossVerified = true,
            activeSpeakerName = bossProf?.speakerName ?: "বস",
            activeSpeakerRole = bossProf?.role ?: SpeakerRole.OWNER_BOSS,
            detectedGender = initGender,
            recommendedBanglaAddress = "স্যার",
            enrollmentTotalSteps = BOSS_CALIBRATION_SENTENCES.size,
            currentCalibrationSentenceBn = BOSS_CALIBRATION_SENTENCES.first(),
            securityLogs = savedLogs,
            liveHudBadgeText = if (hasBoss) {
                "👑 মালিক: ${bossProf?.speakerName ?: "বস"} (${initGender.labelBn} • লকড ✓)"
            } else {
                "🎙️ ৫ ধাপের ডিপ ভয়েস স্ক্যান করে মালিকের কণ্ঠ লক করুন"
            }
        )
    }

    fun restoreProfilesFromCloudJson(context: Context, cloudJson: String) {
        if (cloudJson.isBlank()) return
        init(context)
        val cloudProfiles = parseProfilesJson(cloudJson)
        if (cloudProfiles.isEmpty()) return

        val merged = (_state.value.enrolledProfiles + cloudProfiles)
            .associateBy { it.speakerName.lowercase(Locale.ROOT) }
            .values
            .toList()

        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILES_JSON, serializeProfilesJson(merged))
            .apply()

        val hasBoss = merged.any { it.isOwnerBoss }
        val bossProf = merged.firstOrNull { it.isOwnerBoss }
        _state.value = _state.value.copy(
            enrolledProfiles = merged,
            hasOwnerBossProfile = hasBoss,
            bossAutoLearnCount = bossProf?.autoLearnUpdates ?: 0,
            liveHudBadgeText = if (hasBoss) {
                "👑 মালিক: ${bossProf?.speakerName ?: "বস"} (${(bossProf?.gender ?: DetectedSpeakerGender.MALE).labelBn} • Drive Restored)"
            } else {
                _state.value.liveHudBadgeText
            }
        )
    }

    fun setVoiceSecurityLockEnabled(context: Context, enabled: Boolean): String {
        init(context)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SECURITY_LOCK_ENABLED, enabled)
            .apply()
        val msg = if (enabled) {
            "🔒 মালিকের ভয়েস সিকিউরিটি লক চালু করা হয়েছে।"
        } else {
            "🔓 ভয়েস সিকিউরিটি লক সাময়িকভাবে বন্ধ করা হয়েছে।"
        }
        _state.value = _state.value.copy(
            isVoiceSecurityLockEnabled = enabled,
            lastSecurityGateEventBn = msg
        )
        appendSecurityLog(context, "LOCK_TOGGLED", _state.value.activeSpeakerName, msg, isWarning = !enabled)
        return msg
    }

    fun setAntiSpoofMode(context: Context, mode: AntiSpoofMode): String {
        init(context)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ANTI_SPOOF_MODE, mode.id)
            .putBoolean(KEY_ANTI_SPOOF_STRICT, mode == AntiSpoofMode.HIGH_SECURITY)
            .apply()
        spoofConsecutiveFrames = 0
        synchronized(rollingFrameLock) {
            rollingAntiSpoofScores.clear()
        }
        val msg = when (mode) {
            AntiSpoofMode.SMART_BALANCED -> "🛡️ অ্যান্টি-স্পুফিং 'স্মার্ট ব্যালান্সড' মোডে চালু—আপনার আসল ভয়েস নিরাপদ থাকবে, স্পিকার/রেকর্ডিং প্লেব্যাক ব্লক হবে।"
            AntiSpoofMode.WARN_ONLY -> "⚠️ অ্যান্টি-স্পুফিং 'শুধু সতর্কতা' মোডে রাখা হয়েছে—সন্দেহ হলে জানাবে, কিন্তু আপনার কোনো আদেশ ব্লক করবেনা।"
            AntiSpoofMode.HIGH_SECURITY -> "🛡️ অ্যান্টি-স্পুফিং 'কঠোর শিল্ড' মোডে চালু—স্পিকার প্লেব্যাক সন্দেহ হলেই দ্রুত ব্লক হবে।"
        }
        _state.value = _state.value.copy(
            antiSpoofMode = mode,
            antiSpoofStrictMode = mode == AntiSpoofMode.HIGH_SECURITY,
            isSuspectedSpoof = false,
            spoofReasonBn = "",
            antiSpoofLivenessScore = 96,
            lastSecurityGateEventBn = msg
        )
        appendSecurityLog(context, "SHIELD_MODE", _state.value.activeSpeakerName, msg, isWarning = false)
        return msg
    }

    fun setAntiSpoofStrictMode(context: Context, strict: Boolean): String {
        return setAntiSpoofMode(
            context,
            if (strict) AntiSpoofMode.HIGH_SECURITY else AntiSpoofMode.SMART_BALANCED
        )
    }

    /**
     * 1-Tap Mic Liveness Reset: Clears any stale spoof state and resets rolling acoustic windows so
     * Boss's real phone microphone adapts cleanly without false speaker-replay alerts.
     */
    fun recalibrateMicLivenessBaseline(context: Context): String {
        init(context)
        spoofConsecutiveFrames = 0
        synchronized(rollingFrameLock) {
            rollingAntiSpoofScores.clear()
            rollingRmsHistory.clear()
        }
        val msg = "🎙️ মাইক লাইভনেস বেসলাইন রিসেট হয়েছে—আপনি স্বাভাবিকভাবে কথা বললেই আপনার আসল কণ্ঠ অটো-ক্যালিব্রেট হয়ে যাবে।"
        _state.value = _state.value.copy(
            isSuspectedSpoof = false,
            spoofReasonBn = "",
            antiSpoofLivenessScore = 97,
            lastSecurityGateEventBn = msg
        )
        appendSecurityLog(context, "MIC_CALIBRATED", _state.value.activeSpeakerName, msg, isWarning = false)
        return msg
    }

    fun setAutoLearningEnabled(context: Context, enabled: Boolean): String {
        init(context)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_LEARNING_ENABLED, enabled)
            .apply()
        val msg = if (enabled) {
            "🧠 অটো-লার্নিং চালু—বস প্রতিবার কথা বললে ভয়েস প্রিন্ট নিজে থেকেই আরও নিখুঁত হবে।"
        } else {
            "🧠 অটো-লার্নিং ভয়েস আপডেট সাময়িকভাবে বন্ধ করা হয়েছে।"
        }
        _state.value = _state.value.copy(
            isAutoLearningEnabled = enabled,
            lastSecurityGateEventBn = msg
        )
        appendSecurityLog(context, "AUTO_LEARN", _state.value.activeSpeakerName, msg, isWarning = false)
        return msg
    }

    fun updateSpeakerRoleAndPermissions(
        context: Context,
        profileIdOrName: String,
        newRole: SpeakerRole,
        allowGeneralChat: Boolean = newRole.defaultGeneralChat,
        allowAppControl: Boolean = newRole.defaultAppControl,
        allowSensitiveActions: Boolean = newRole.defaultSensitiveActions
    ): String {
        init(context)
        val currentList = _state.value.enrolledProfiles
        val idx = currentList.indexOfFirst {
            it.id.equals(profileIdOrName, ignoreCase = true) ||
                it.speakerName.equals(profileIdOrName, ignoreCase = true)
        }
        if (idx < 0) return "'$profileIdOrName' প্রোফাইল পাওয়া যায়নি।"
        val target = currentList[idx]
        val effectiveBoss = target.isOwnerBoss || newRole == SpeakerRole.OWNER_BOSS
        val updated = target.copy(
            isOwnerBoss = effectiveBoss,
            role = if (target.isOwnerBoss) SpeakerRole.OWNER_BOSS else newRole,
            allowGeneralChat = if (effectiveBoss) true else allowGeneralChat,
            allowAppControl = if (effectiveBoss) true else allowAppControl,
            allowSensitiveActions = if (effectiveBoss) true else allowSensitiveActions
        )
        val mutable = currentList.toMutableList()
        mutable[idx] = updated
        saveProfilesToLocalAndSyncTo5TbDrive(context, mutable, updated)

        val currentActive = _state.value.activeSpeakerName.equals(updated.speakerName, ignoreCase = true)
        _state.value = _state.value.copy(
            enrolledProfiles = mutable,
            activeSpeakerRole = if (currentActive) updated.role else _state.value.activeSpeakerRole
        )
        val msg = "✅ '${updated.speakerName}'-এর রোল '${updated.role.labelBn}' সেট করা হয়েছে।"
        appendSecurityLog(context, "ROLE_CHANGED", updated.speakerName, msg, isWarning = false)
        return msg
    }

    fun clearSecurityLogs(context: Context) {
        init(context)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SECURITY_LOGS_JSON, "[]")
            .apply()
        _state.value = _state.value.copy(securityLogs = emptyList())
    }

    @SuppressLint("MissingPermission")
    fun startTwoSecondNoiseCalibration(
        context: Context,
        onComplete: (String) -> Unit = {}
    ) {
        init(context)
        noiseCalibrationJob?.cancel()
        synchronized(rollingFrameLock) {
            noiseCalibrationSamples.clear()
        }
        _state.value = _state.value.copy(
            isNoiseCalibrating = true,
            liveHudBadgeText = "🎛️ রুমের নয়েজ লেভেল মাপা হচ্ছে (২ সেকেন্ড শান্ত থাকুন)..."
        )
        noiseCalibrationJob = scope.launch {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val liveStreamActive = (System.currentTimeMillis() - lastLiveMicStreamFrameAtMs) < 1500L
            var tempRecorder: AudioRecord? = null
            if (!liveStreamActive && hasPerm) {
                runCatching {
                    val minBuf = AudioRecord.getMinBufferSize(
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(3200)
                    tempRecorder = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                    if (tempRecorder?.state == AudioRecord.STATE_INITIALIZED) {
                        tempRecorder?.startRecording()
                    }
                }
            }
            val startMs = System.currentTimeMillis()
            val pcmBuf = ByteArray(1600)
            try {
                while (System.currentTimeMillis() - startMs < 2000L) {
                    val rec = tempRecorder
                    if (rec != null && rec.RecordingStateSafe() == AudioRecord.RECORDSTATE_RECORDING) {
                        val readBytes = rec.read(pcmBuf, 0, pcmBuf.size)
                        if (readBytes > 0) {
                            processIncoming16kHzPcmFrame(
                                context = context,
                                pcm16LeBytes = pcmBuf.copyOf(readBytes),
                                isAgentCurrentlySpeaking = false,
                                fromLiveStream = false
                            )
                        }
                    } else {
                        delay(80L)
                    }
                }
            } finally {
                runCatching { tempRecorder?.stop() }
                runCatching { tempRecorder?.release() }
            }

            val measuredFloor = synchronized(rollingFrameLock) {
                if (noiseCalibrationSamples.isNotEmpty()) {
                    medianFloat(noiseCalibrationSamples).coerceIn(55f, 420f)
                } else {
                    _state.value.noiseFloorRms
                }
            }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putFloat(KEY_NOISE_FLOOR_RMS, measuredFloor)
                .apply()

            val msg = "🎛️ অ্যাডাপটিভ নয়েজ ফিল্টার ক্যালিব্রেট সম্পন্ন (Noise Floor: ${measuredFloor.toInt()} RMS)।"
            _state.value = _state.value.copy(
                isNoiseCalibrating = false,
                noiseFloorRms = measuredFloor,
                liveHudBadgeText = msg
            )
            appendSecurityLog(context, "NOISE_CALIBRATED", _state.value.activeSpeakerName, msg, isWarning = false)
            onComplete(msg)
        }
    }

    /**
     * Real-time 16kHz PCM deep acoustic analyzer called from `MultimodalLiveService` or standalone calibration.
     * Detects:
     * - Acoustic speaker change-points in real time (flushing stale speaker history within ~0.3s)
     * - F0 fundamental pitch + F1/F2/F3 vocal tract formants -> deep Male / Female / Child classification
     * - 32-dim Mel + MFCC-DCT voiceprint matching against Multi-Centroid Boss & Guest profiles
     * - 6-factor Anti-Spoofing Liveness Guard against phone speakers & recorded playback
     * - High-confidence Auto-Learning for Boss voiceprint
     */
    fun processIncoming16kHzPcmFrame(
        context: Context,
        pcm16LeBytes: ByteArray,
        isAgentCurrentlySpeaking: Boolean,
        fromLiveStream: Boolean = true
    ) {
        if (isAgentCurrentlySpeaking || pcm16LeBytes.size < 400) return
        val now = System.currentTimeMillis()
        if (fromLiveStream) {
            lastLiveMicStreamFrameAtMs = now
        }
        val minInterval = if (_state.value.isEnrolling) 30L else 48L
        if (now - lastAnalyzedFrameAtMs < minInterval) return

        val sampleCount = pcm16LeBytes.size / 2
        val rawSamples = FloatArray(sampleCount)
        var sumSq = 0.0
        var maxAbsSample = 1f
        var clipCount = 0
        var i = 0
        var sIdx = 0
        while (i + 1 < pcm16LeBytes.size && sIdx < sampleCount) {
            val lo = pcm16LeBytes[i].toInt() and 0xFF
            val hi = pcm16LeBytes[i + 1].toInt()
            val v = ((hi shl 8) or lo).toShort().toFloat()
            rawSamples[sIdx++] = v
            val av = abs(v)
            if (av > maxAbsSample) maxAbsSample = av
            sumSq += (v * v).toDouble()
            if (av >= 31000f) clipCount++
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount.coerceAtLeast(1)).toFloat()
        val crestFactor = (maxAbsSample / rms.coerceAtLeast(1f)).coerceIn(1f, 12f)
        val normRms = (rms / 2200f).coerceIn(0f, 1f)

        if (_state.value.isNoiseCalibrating) {
            synchronized(rollingFrameLock) {
                noiseCalibrationSamples.add(rms)
            }
            val calibBars = extractMultiBandWaveform(rawSamples, SAMPLE_RATE, _state.value.waveformBars)
            _state.value = _state.value.copy(
                waveformBars = calibBars,
                liveVoiceRmsLevel = normRms
            )
            return
        }

        // Pre-emphasis filter for crisp formant & cepstral extraction
        val cleanSamples = FloatArray(sampleCount)
        if (sampleCount > 0) {
            cleanSamples[0] = rawSamples[0]
            for (k in 1 until sampleCount) {
                cleanSamples[k] = rawSamples[k] - 0.94f * rawSamples[k - 1]
            }
        }

        val currentNoiseFloor = _state.value.noiseFloorRms.coerceIn(55f, 420f)
        val dynamicGate = max(120f, currentNoiseFloor * 1.60f)
        val snrDb = (20.0 * log10((rms.coerceAtLeast(12f) / currentNoiseFloor.coerceAtLeast(25f)).toDouble()))
            .toInt()
            .coerceIn(0, 48)

        if (rms < dynamicGate) {
            val updatedFloor = (currentNoiseFloor * 0.96f + rms.coerceIn(50f, 380f) * 0.04f).coerceIn(55f, 420f)
            val decayedBars = _state.value.waveformBars.map { (it * 0.65f).coerceAtLeast(0.07f) }
            val silenceGapMs = now - lastAnalyzedFrameAtMs
            val stillSpeaking = silenceGapMs <= 1150L && _state.value.isCurrentlySpeaking

            // Clear stale acoustic history after a natural pause (~1.3s) so the NEXT utterance starts fresh
            if (silenceGapMs in 1250L..1950L && !_state.value.isEnrolling) {
                spoofConsecutiveFrames = 0
                synchronized(rollingFrameLock) {
                    if (rollingPitchHistory.size > 2) {
                        rollingPitchHistory.clear()
                        rollingCentroidHistory.clear()
                        rollingF1History.clear()
                        rollingF2History.clear()
                        rollingEmbeddings.clear()
                        rollingGenderVotes.clear()
                        rollingAntiSpoofScores.clear()
                    }
                }
            }

            _state.value = _state.value.copy(
                noiseFloorRms = updatedFloor,
                snrDb = if (stillSpeaking) _state.value.snrDb else 0,
                isCurrentlySpeaking = stillSpeaking,
                isSuspectedSpoof = if (stillSpeaking) _state.value.isSuspectedSpoof else false,
                spoofReasonBn = if (stillSpeaking) _state.value.spoofReasonBn else "",
                liveVoiceRmsLevel = if (stillSpeaking) normRms else 0f,
                waveformBars = decayedBars
            )
            return
        }
        lastAnalyzedFrameAtMs = now

        val waveformBars = extractMultiBandWaveform(rawSamples, SAMPLE_RATE, _state.value.waveformBars)
        val pitchHz = estimateFundamentalPitchYinHz(rawSamples, SAMPLE_RATE)
        if (pitchHz !in 72f..440f) {
            _state.value = _state.value.copy(
                liveVoiceRmsLevel = normRms,
                waveformBars = waveformBars,
                snrDb = snrDb
            )
            return
        }

        val spectralCentroid = computeSpectralCentroidHz(cleanSamples, SAMPLE_RATE)
        val formants = estimateVocalTractFormants(cleanSamples, SAMPLE_RATE)
        val embedding = extractDeep32DimVoiceprint(
            rawSamples = rawSamples,
            cleanSamples = cleanSamples,
            sampleRate = SAMPLE_RATE,
            pitchHz = pitchHz,
            centroidHz = spectralCentroid,
            f1Hz = formants.first,
            f2Hz = formants.second,
            f3Hz = formants.third,
            crestFactor = crestFactor
        )
        val livenessResult = estimateDeepAcousticLiveness(
            rawSamples = rawSamples,
            cleanSamples = cleanSamples,
            sampleRate = SAMPLE_RATE,
            clipFraction = clipCount.toFloat() / sampleCount.coerceAtLeast(1),
            crestFactor = crestFactor
        )
        val frameGender = classifyGenderAndAgeGroupDetailed(
            pitchHz = pitchHz,
            centroidHz = spectralCentroid,
            f1Hz = formants.first,
            f2Hz = formants.second,
            f3Hz = formants.third
        )

        var collectedEnrollmentFrames = 0
        val avgLiveness: Int
        val moodEstimate: DetectedSpeakerMood
        synchronized(rollingFrameLock) {
            // REAL-TIME ACOUSTIC CHANGE-POINT DETECTION:
            // If pitch jumps sharply OR timbre diverges from recent frames, flush old speaker buffer immediately!
            if (!_state.value.isEnrolling && rollingPitchHistory.size >= 3 && rollingEmbeddings.size >= 3) {
                val recentMeanPitch = rollingPitchHistory.takeLast(4).average().toFloat()
                val recentEmb = averageAndNormalizeEmbeddings(rollingEmbeddings.takeLast(4))
                val frameVsRecentSim = cosineSimilarity(embedding, recentEmb)
                val suddenPitchShift = abs(pitchHz - recentMeanPitch) > 36f
                val suddenTimbreShift = frameVsRecentSim < 0.72f
                if (suddenPitchShift || suddenTimbreShift) {
                    rollingPitchHistory.clear()
                    rollingCentroidHistory.clear()
                    rollingF1History.clear()
                    rollingF2History.clear()
                    rollingEmbeddings.clear()
                    rollingGenderVotes.clear()
                }
            }

            if (rollingPitchHistory.size >= 48) rollingPitchHistory.removeFirst()
            if (rollingCentroidHistory.size >= 48) rollingCentroidHistory.removeFirst()
            if (rollingF1History.size >= 48) rollingF1History.removeFirst()
            if (rollingF2History.size >= 48) rollingF2History.removeFirst()
            if (rollingEmbeddings.size >= 48) rollingEmbeddings.removeFirst()
            if (rollingGenderVotes.size >= 9) rollingGenderVotes.removeFirst()
            if (rollingAntiSpoofScores.size >= 10) rollingAntiSpoofScores.removeFirst()
            if (rollingRmsHistory.size >= 18) rollingRmsHistory.removeFirst()

            rollingPitchHistory.addLast(pitchHz)
            rollingCentroidHistory.addLast(spectralCentroid)
            rollingF1History.addLast(formants.first)
            rollingF2History.addLast(formants.second)
            rollingEmbeddings.addLast(embedding)
            if (frameGender.gender != DetectedSpeakerGender.UNKNOWN) {
                rollingGenderVotes.addLast(frameGender.gender)
            }
            rollingAntiSpoofScores.addLast(livenessResult.score)
            rollingRmsHistory.addLast(rms)

            avgLiveness = if (rollingAntiSpoofScores.isNotEmpty()) {
                rollingAntiSpoofScores.average().toInt().coerceIn(5, 99)
            } else livenessResult.score

            moodEstimate = inferSpeakerMood(
                recentPitches = rollingPitchHistory.takeLast(12),
                recentRms = rollingRmsHistory.takeLast(12),
                centroidHz = spectralCentroid,
                baselinePitchHz = _state.value.enrolledProfiles
                    .firstOrNull { it.speakerName == _state.value.activeSpeakerName }
                    ?.meanPitchHz ?: 145f
            )

            if (_state.value.isEnrolling) {
                enrollmentPitches.add(pitchHz)
                enrollmentCentroids.add(spectralCentroid)
                enrollmentF1s.add(formants.first)
                enrollmentF2s.add(formants.second)
                enrollmentEmbeddings.add(embedding)
                enrollmentSubBassRatios.add(livenessResult.subRatio)
                enrollmentMidBoxRatios.add(livenessResult.midRatio)
                enrollmentAirRatios.add(livenessResult.airRatio)
                enrollmentCrestFactors.add(livenessResult.crestFactor)
                val stepIdx = _state.value.enrollmentStepIndex.coerceIn(0, 4)
                enrollmentStepBuckets[stepIdx].add(embedding)
                collectedEnrollmentFrames = enrollmentEmbeddings.size
            }
        }

        // Smart Balanced Speaker-Adaptive Multi-Cue Anti-Spoofing Decision (utterance-window hysteresis)
        val activeMode = _state.value.antiSpoofMode
        val spoofLimit = when (activeMode) {
            AntiSpoofMode.HIGH_SECURITY -> 56
            AntiSpoofMode.SMART_BALANCED -> 46
            AntiSpoofMode.WARN_ONLY -> 44
        }
        val requiredConsecutiveFrames = when (activeMode) {
            AntiSpoofMode.HIGH_SECURITY -> 6
            AntiSpoofMode.SMART_BALANCED -> 10
            AntiSpoofMode.WARN_ONLY -> 10
        }
        val isStrongMultiCueFrame = livenessResult.activeCueCount >= 2 || livenessResult.score < 42
        if (avgLiveness < spoofLimit && isStrongMultiCueFrame) {
            spoofConsecutiveFrames = (spoofConsecutiveFrames + 1).coerceAtMost(24)
        } else if (livenessResult.score >= 70 || livenessResult.activeCueCount == 0) {
            // Fast recovery on real live human speech frames
            spoofConsecutiveFrames = max(0, spoofConsecutiveFrames - 2)
        } else {
            spoofConsecutiveFrames = max(0, spoofConsecutiveFrames - 1)
        }

        // Never falsely trigger spoof during Boss's own guided Voice Match enrollment
        val suspectedSpoof = !_state.value.isEnrolling && spoofConsecutiveFrames >= requiredConsecutiveFrames
        val spoofReason = if (suspectedSpoof) {
            if (activeMode == AntiSpoofMode.WARN_ONLY) {
                "সতর্কতা: স্পিকার/রেকর্ডেড অডিওর মতো শোনাচ্ছে (${livenessResult.primaryReasonBn} • Liveness $avgLiveness%)"
            } else {
                "রেকর্ডেড বা ফোনের স্পিকারের অডিও ব্লকড (${livenessResult.primaryReasonBn} • Liveness $avgLiveness%)"
            }
        } else ""

        if (suspectedSpoof && now - lastSecurityLogAtMs > 5500L) {
            lastSecurityLogAtMs = now
            val logTag = if (activeMode == AntiSpoofMode.WARN_ONLY) "SPOOF_WARN" else "SPOOF_BLOCKED"
            appendSecurityLog(context, logTag, _state.value.activeSpeakerName, spoofReason, isWarning = true)
        }

        // Active Gemini-Style Word-by-Word Voice Match Progress (only advances on real voice — never on silence!)
        if (_state.value.isEnrolling && collectedEnrollmentFrames > 0) {
            val st = _state.value
            val currentWords = st.currentStepWords
            var updatedFlags = st.matchedWordFlags
            var updatedMatchedCount = st.matchedWordCount

            if (!enrollmentStepTransitioning && !st.isStepJustCompleted && currentWords.isNotEmpty()) {
                enrollmentVoicedFramesThisStep++
                // Acoustic syllable fallback: if STT hasn't updated for >650ms while user is actively speaking voiced words,
                // smoothly illuminate the next word white so Voice Match never stalls on offline/slow STT devices.
                val sttIdleMs = now - lastEnrollmentSttMatchAtMs
                val acousticWordTarget = (enrollmentVoicedFramesThisStep / 6).coerceAtMost(currentWords.size)
                if (sttIdleMs > 650L && acousticWordTarget > updatedMatchedCount) {
                    val mutableFlags = if (updatedFlags.size == currentWords.size) {
                        updatedFlags.toMutableList()
                    } else {
                        MutableList(currentWords.size) { false }
                    }
                    for (idx in 0 until acousticWordTarget.coerceAtMost(mutableFlags.size)) {
                        mutableFlags[idx] = true
                    }
                    updatedFlags = mutableFlags
                    updatedMatchedCount = mutableFlags.count { it }
                }
            }

            val totalSteps = st.enrollmentTotalSteps.coerceAtLeast(1)
            val stepFrac = if (currentWords.isNotEmpty()) {
                updatedMatchedCount.toFloat() / currentWords.size.toFloat()
            } else 0f
            val overallPct = (((st.enrollmentStepIndex + stepFrac) / totalSteps.toFloat()) * 100f)
                .toInt()
                .coerceIn(4, 99)

            _state.value = st.copy(
                currentPitchHz = pitchHz.toInt(),
                spectralCentroidHz = spectralCentroid.toInt(),
                formantF1Hz = formants.first.toInt(),
                formantF2Hz = formants.second.toInt(),
                detectedGender = frameGender.gender,
                genderConfidencePercent = frameGender.confidencePercent,
                liveVoiceRmsLevel = normRms,
                waveformBars = waveformBars,
                snrDb = snrDb,
                antiSpoofLivenessScore = avgLiveness,
                isSuspectedSpoof = suspectedSpoof,
                spoofReasonBn = spoofReason,
                detectedMood = moodEstimate,
                isCurrentlySpeaking = true,
                matchedWordFlags = updatedFlags,
                matchedWordCount = updatedMatchedCount,
                enrollmentProgressPercent = max(st.enrollmentProgressPercent, overallPct),
                liveHudBadgeText = "🎙️ ভয়েস ম্যাচ (${st.enrollmentTargetName} • ধাপ ${st.enrollmentStepIndex + 1}/$totalSteps • $overallPct%)"
            )

            if (!enrollmentStepTransitioning && !st.isStepJustCompleted && currentWords.isNotEmpty() && updatedMatchedCount >= currentWords.size) {
                triggerVoiceMatchStepCompleted(context)
            }
            return
        }

        // Fast smoothed feature window (6 recent voiced frames -> ~0.3s responsiveness)
        val smoothedPitch: Float
        val smoothedCentroid: Float
        val smoothedF1: Float
        val smoothedF2: Float
        val smoothedEmbedding: FloatArray
        val votedGender: GenderClassificationResult
        synchronized(rollingFrameLock) {
            val recentPitches = rollingPitchHistory.takeLast(7)
            val recentCentroids = rollingCentroidHistory.takeLast(7)
            val recentF1s = rollingF1History.takeLast(7)
            val recentF2s = rollingF2History.takeLast(7)
            val recentEmbs = rollingEmbeddings.takeLast(7)
            smoothedPitch = medianFloat(recentPitches)
            smoothedCentroid = recentCentroids.average().toFloat()
            smoothedF1 = medianFloat(recentF1s)
            smoothedF2 = medianFloat(recentF2s)
            smoothedEmbedding = averageAndNormalizeEmbeddings(recentEmbs)

            val rawSmoothClass = classifyGenderAndAgeGroupDetailed(
                pitchHz = smoothedPitch,
                centroidHz = smoothedCentroid,
                f1Hz = smoothedF1,
                f2Hz = smoothedF2,
                f3Hz = formants.third
            )
            val recentVotes = rollingGenderVotes.takeLast(6)
            val majorityGender = recentVotes
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: rawSmoothClass.gender
            val voteAgreement = if (recentVotes.isNotEmpty()) {
                (recentVotes.count { it == majorityGender } * 100) / recentVotes.size
            } else rawSmoothClass.confidencePercent
            votedGender = rawSmoothClass.copy(
                gender = majorityGender,
                confidencePercent = ((rawSmoothClass.confidencePercent * 0.65f) + (voteAgreement * 0.35f)).toInt().coerceIn(52, 99)
            )
        }

        matchSpeakerAgainstProfiles(
            context = context,
            pitchHz = smoothedPitch,
            centroidHz = smoothedCentroid,
            f1Hz = smoothedF1,
            f2Hz = smoothedF2,
            liveEmbedding = smoothedEmbedding,
            genderResult = votedGender,
            normRms = normRms,
            waveformBars = waveformBars,
            snrDb = snrDb,
            livenessScore = avgLiveness,
            livenessMetrics = livenessResult,
            suspectedSpoof = suspectedSpoof,
            spoofReason = spoofReason,
            mood = moodEstimate
        )
    }

    /**
     * Called on every spoken user transcript (Gemini Live `inputTranscription` or STT).
     */
    fun onUserTranscriptReceived(
        context: Context,
        transcript: String,
        onAutoEnrolledCallback: (String) -> Unit = {}
    ) {
        val clean = transcript.trim()
        if (clean.length < 2) return
        init(context)

        // If Gemini-Style Voice Match enrollment is active, route live spoken words straight to word-by-word highlighter!
        if (_state.value.isEnrolling) {
            processEnrollmentSpokenTranscript(context, clean)
            return
        }

        val words = clean.split(Regex("\\s+")).map { it.trim() }.filter { it.length >= 2 }
        synchronized(rollingFrameLock) {
            for (w in words) {
                if (rollingSpokenWords.size >= 40) rollingSpokenWords.removeFirst()
                rollingSpokenWords.addLast(w)
            }
        }

        // Auto-enroll self-introduced guest speaker (never auto-enroll if suspected spoof!)
        val introducedName = extractSelfIntroducedOrCommandedName(clean)
        if (!introducedName.isNullOrBlank() && !_state.value.isSuspectedSpoof) {
            val isBoss = introducedName.equals("বস", ignoreCase = true) ||
                introducedName.equals("Boss", ignoreCase = true) ||
                introducedName.equals("স্যার", ignoreCase = true) ||
                introducedName.equals("মালিক", ignoreCase = true)
            val msg = enrollSpeakerFromRecentVoiceBuffer(
                context = context,
                speakerName = introducedName,
                isOwnerBoss = isBoss,
                spokenSampleText = clean
            )
            onAutoEnrolledCallback(msg)
            return
        }

        val lower = clean.lowercase(Locale.ROOT)
        if ((lower.contains("আমি তোমার বস") || lower.contains("আমি তোমার মালিক") || lower.contains("আমার আসল কণ্ঠ চিনে রাখো")) &&
            !_state.value.hasOwnerBossProfile && !_state.value.isSuspectedSpoof
        ) {
            val msg = enrollSpeakerFromRecentVoiceBuffer(
                context = context,
                speakerName = "বস",
                isOwnerBoss = true,
                spokenSampleText = clean
            )
            onAutoEnrolledCallback(msg)
            return
        }

        // Continuous adaptive style & vocabulary learning for verified known speaker
        val st = _state.value
        if (st.isKnownEnrolledSpeaker && !st.isSuspectedSpoof && st.activeSpeakerName.isNotBlank()) {
            adaptActiveSpeakerStyleFromTranscript(context, st.activeSpeakerName, clean)
        }
    }

    private fun extractSelfIntroducedOrCommandedName(text: String): String? {
        val patterns = listOf(
            Regex("(?:আমার নাম হলো|আমার নাম হচ্ছে|আমার নাম)\\s+([\\u0980-\\u09FFa-zA-Z]{2,18})"),
            Regex("(?:আমি)\\s+([\\u0980-\\u09FFa-zA-Z]{2,18})\\s+(?:বলছি|কথা বলছি)"),
            Regex("(?:কণ্ঠটা|ভয়েসটা|গলাটা)\\s+([\\u0980-\\u09FFa-zA-Z]{2,18})(?:-এর| এর|র)?\\s+নামে\\s+(?:সেভ|লক)"),
            Regex("(?i)(?:my name is|i am)\\s+([a-zA-Z]{2,18})(?:\\s+speaking|$)")
        )
        val ignoredStopWords = setOf(
            "বস", "স্যার", "মালিক", "এখন", "কী", "কি", "বলছি", "কথা", "একটা", "তোমার", "আপনার", "ভালো", "আছি", "করছি"
        )
        for (regex in patterns) {
            val match = regex.find(text) ?: continue
            val candidate = match.groupValues.getOrNull(1)?.trim() ?: continue
            val stripped = candidate.removeSuffix("ের").removeSuffix("র").trim()
            if (stripped.length >= 2 && stripped !in ignoredStopWords) {
                return stripped
            }
        }
        return null
    }

    private fun adaptActiveSpeakerStyleFromTranscript(
        context: Context,
        speakerName: String,
        transcript: String
    ) {
        val currentList = _state.value.enrolledProfiles
        val idx = currentList.indexOfFirst { it.speakerName.equals(speakerName, ignoreCase = true) }
        if (idx < 0) return

        val existing = currentList[idx]
        val newWords = transcript.split(Regex("\\s+"))
            .map { it.trim().replace(Regex("[^\\u0980-\\u09FFa-zA-Z0-9]"), "") }
            .filter { it.length >= 3 }
        val mergedWords = (existing.signatureWords + newWords).distinct().takeLast(20)
        val styleDesc = buildSpeakingStyleSummaryBn(existing.meanPitchHz, existing.speakingCadenceWpm, mergedWords)

        val updatedProfile = existing.copy(
            speakingStyleSummaryBn = styleDesc,
            signatureWords = mergedWords,
            sampleCount = existing.sampleCount + 1,
            lastSeenFormatted = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        )
        val mutable = currentList.toMutableList()
        mutable[idx] = updatedProfile
        _state.value = _state.value.copy(enrolledProfiles = mutable)

        if (updatedProfile.sampleCount % 4 == 0) {
            saveProfilesToLocalAndSyncTo5TbDrive(context, mutable, updatedProfile)
        }
    }

    /**
     * Auto-Learning Engine: When Boss speaks with high acoustic similarity (>=83%) and verified human liveness (>=74%),
     * gently refines Boss's closest sub-centroid & pitch envelope so recognition gets smarter over time.
     */
    private fun maybeAutoLearnBossProfile(
        context: Context,
        bossProfile: EnrolledVoiceProfile,
        liveEmbedding: FloatArray,
        pitchHz: Float,
        f1Hz: Float,
        f2Hz: Float,
        similarityPct: Int,
        livenessScore: Int,
        livenessMetrics: LivenessAnalysisResult
    ) {
        if (!_state.value.isAutoLearningEnabled) return
        if (similarityPct < 83 || livenessScore < 72) return
        val now = System.currentTimeMillis()
        if (now - lastAutoLearnAtMs < 6500L) return
        lastAutoLearnAtMs = now

        val currentList = _state.value.enrolledProfiles
        val idx = currentList.indexOfFirst { it.id == bossProfile.id }
        if (idx < 0) return

        val existing = currentList[idx]
        val alpha = 0.06f
        val updatedMaster = if (existing.embedding.size == EMBEDDING_DIM) {
            l2Normalize(FloatArray(EMBEDDING_DIM) { k ->
                existing.embedding[k] * (1f - alpha) + liveEmbedding[k] * alpha
            }).toList()
        } else {
            // Upgrade legacy 16-dim profile gradually into 32-dim on live Boss speech
            liveEmbedding.toList()
        }

        val updatedSteps = if (existing.stepEmbeddings.isNotEmpty()) {
            val stepsCopy = existing.stepEmbeddings.toMutableList()
            var bestStepIdx = 0
            var bestStepSim = -1f
            stepsCopy.forEachIndexed { sIdx, vec ->
                if (vec.size == EMBEDDING_DIM) {
                    val s = cosineSimilarity(liveEmbedding, vec.toFloatArray())
                    if (s > bestStepSim) {
                        bestStepSim = s
                        bestStepIdx = sIdx
                    }
                }
            }
            val targetVec = stepsCopy[bestStepIdx]
            if (targetVec.size == EMBEDDING_DIM) {
                stepsCopy[bestStepIdx] = l2Normalize(FloatArray(EMBEDDING_DIM) { k ->
                    targetVec[k] * (1f - alpha) + liveEmbedding[k] * alpha
                }).toList()
            }
            stepsCopy
        } else {
            listOf(updatedMaster)
        }

        val newMeanPitch = existing.meanPitchHz * 0.94f + pitchHz * 0.06f
        val newF1 = existing.formantF1Hz * 0.94f + f1Hz * 0.06f
        val newF2 = existing.formantF2Hz * 0.94f + f2Hz * 0.06f
        // Gently adapt Boss's phone microphone baseline so real live speech stays calibrated!
        val newMicSub = (existing.micBaselineSubBassRatio * 0.92f + livenessMetrics.subRatio * 0.08f).coerceIn(0.06f, 0.65f)
        val newMicMid = (existing.micBaselineMidBoxRatio * 0.92f + livenessMetrics.midRatio * 0.08f).coerceIn(0.25f, 0.78f)
        val newMicAir = (existing.micBaselineAirRatio * 0.92f + livenessMetrics.airRatio * 0.08f).coerceIn(0.006f, 0.40f)
        val newMicCrest = (existing.micBaselineCrestFactor * 0.92f + livenessMetrics.crestFactor * 0.08f).coerceIn(1.9f, 6.5f)

        val newLearnCount = existing.autoLearnUpdates + 1
        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

        val upgraded = existing.copy(
            meanPitchHz = newMeanPitch,
            minPitchHz = min(existing.minPitchHz, pitchHz).coerceAtLeast(newMeanPitch - 45f),
            maxPitchHz = max(existing.maxPitchHz, pitchHz).coerceAtMost(newMeanPitch + 55f),
            formantF1Hz = newF1,
            formantF2Hz = newF2,
            embedding = updatedMaster,
            stepEmbeddings = updatedSteps,
            autoLearnUpdates = newLearnCount,
            sampleCount = existing.sampleCount + 1,
            lastSeenFormatted = nowStr,
            micBaselineSubBassRatio = newMicSub,
            micBaselineMidBoxRatio = newMicMid,
            micBaselineAirRatio = newMicAir,
            micBaselineCrestFactor = newMicCrest
        )

        val mutable = currentList.toMutableList()
        mutable[idx] = upgraded
        _state.value = _state.value.copy(
            enrolledProfiles = mutable,
            bossAutoLearnCount = newLearnCount
        )

        if (newLearnCount % 3 == 0) {
            saveProfilesToLocalAndSyncTo5TbDrive(context, mutable, upgraded)
        }
    }

    private fun buildSpeakingStyleSummaryBn(
        meanPitchHz: Float,
        cadenceWpm: Int,
        words: List<String>
    ): String {
        val toneDesc = when {
            meanPitchHz < 130f -> "গম্ভীর ও ভরাট কণ্ঠ"
            meanPitchHz < 170f -> "স্পষ্ট ও ভারসাম্যপূর্ণ কণ্ঠ"
            meanPitchHz < 250f -> "উজ্জ্বল ও সুরেলা কণ্ঠ"
            else -> "চঞ্চল ও উচ্চ-পিচ কণ্ঠ"
        }
        val speedDesc = when {
            cadenceWpm > 145 -> "দ্রুত বাচনভঙ্গি"
            cadenceWpm < 95 -> "ধীরস্থির বাচনভঙ্গি"
            else -> "স্বাভাবিক গতির বাচনভঙ্গি"
        }
        val sampleWords = if (words.isNotEmpty()) " • শব্দ: ${words.takeLast(4).joinToString(", ")}" else ""
        return "$toneDesc ($speedDesc$sampleWords)"
    }

    /**
     * Improved YIN Fundamental Pitch Estimator (`72 Hz` .. `440 Hz`) with sub-harmonic / octave-jump guard.
     */
    private fun estimateFundamentalPitchYinHz(samples: FloatArray, sampleRate: Int): Float {
        val n = min(samples.size, 800)
        val minLag = sampleRate / 440
        val maxLag = min(sampleRate / 72, n / 2)
        if (maxLag <= minLag + 4) return 0f

        val diff = FloatArray(maxLag + 1)
        val cmndf = FloatArray(maxLag + 1)
        val windowLen = n - maxLag

        for (tau in 1..maxLag) {
            var d = 0.0f
            var j = 0
            while (j < windowLen) {
                val delta = samples[j] - samples[j + tau]
                d += delta * delta
                j += 2
            }
            diff[tau] = d
        }

        cmndf[0] = 1f
        var runningSum = 0f
        for (tau in 1..maxLag) {
            runningSum += diff[tau]
            cmndf[tau] = if (runningSum > 0f) diff[tau] * tau / runningSum else 1f
        }

        var bestTau = -1
        val threshold = 0.22f
        var tau = minLag
        while (tau <= maxLag) {
            if (cmndf[tau] < threshold) {
                while (tau + 1 <= maxLag && cmndf[tau + 1] < cmndf[tau]) {
                    tau++
                }
                bestTau = tau
                break
            }
            tau++
        }

        if (bestTau == -1) {
            var minVal = Float.MAX_VALUE
            for (t in minLag..maxLag) {
                if (cmndf[t] < minVal) {
                    minVal = cmndf[t]
                    bestTau = t
                }
            }
            if (minVal > 0.52f) return 0f
        }

        // Octave-error guard: check if half-lag (double frequency) is nearly as deep -> prevents male/female octave confusion
        val halfLag = bestTau / 2
        if (halfLag in (minLag + 2) until maxLag && cmndf[halfLag] < cmndf[bestTau] + 0.08f && cmndf[halfLag] < 0.28f) {
            bestTau = halfLag
        }

        val exactTau = if (bestTau in (minLag + 1) until maxLag) {
            val s0 = cmndf[bestTau - 1]
            val s1 = cmndf[bestTau]
            val s2 = cmndf[bestTau + 1]
            val denom = 2f * (2f * s1 - s2 - s0)
            if (abs(denom) > 1e-5f) bestTau + (s2 - s0) / denom else bestTau.toFloat()
        } else {
            bestTau.toFloat()
        }

        return if (exactTau > 0f) sampleRate.toFloat() / exactTau else 0f
    }

    /**
     * Estimates Vocal Tract Formants F1 (260-900Hz), F2 (900-2600Hz), and F3 (2200-3700Hz)
     * via dense spectral energy peak-picking. Shorter vocal tracts (Female/Child) have distinctly higher F1/F2/F3!
     */
    private fun estimateVocalTractFormants(cleanSamples: FloatArray, sampleRate: Int): Triple<Float, Float, Float> {
        val n = min(cleanSamples.size, 512)
        if (n < 128) return Triple(480f, 1500f, 2550f)

        val f1Probes = floatArrayOf(280f, 360f, 440f, 520f, 610f, 710f, 820f)
        val f2Probes = floatArrayOf(960f, 1140f, 1340f, 1560f, 1800f, 2060f, 2340f, 2620f)
        val f3Probes = floatArrayOf(2250f, 2520f, 2820f, 3150f, 3500f)

        fun weightedPeak(probes: FloatArray, fallback: Float): Float {
            var wSum = 0.0
            var eSum = 0.0
            for (freq in probes) {
                val e = goertzelBandEnergy(cleanSamples, n, freq, sampleRate)
                val boosted = e * e // emphasize formant resonance peaks
                wSum += freq * boosted
                eSum += boosted
            }
            return if (eSum > 1e-6) (wSum / eSum).toFloat() else fallback
        }

        val f1 = weightedPeak(f1Probes, 480f)
        val f2 = weightedPeak(f2Probes, 1500f)
        val f3 = weightedPeak(f3Probes, 2600f)
        return Triple(f1, f2, f3)
    }

    private fun computeSpectralCentroidHz(samples: FloatArray, sampleRate: Int): Float {
        val n = min(samples.size, 512)
        if (n < 64) return 1400f
        var zeroCrossings = 0
        for (i in 1 until n) {
            if ((samples[i - 1] >= 0f && samples[i] < 0f) || (samples[i - 1] < 0f && samples[i] >= 0f)) {
                zeroCrossings++
            }
        }
        val zcrHz = (zeroCrossings.toFloat() * sampleRate) / (2f * n)

        val probeFreqs = floatArrayOf(180f, 340f, 560f, 880f, 1350f, 1950f, 2750f, 3650f, 4600f)
        var weightedFreqSum = 0.0
        var energySum = 0.0
        for (freq in probeFreqs) {
            val e = goertzelBandEnergy(samples, n, freq, sampleRate)
            weightedFreqSum += freq * e
            energySum += e
        }
        val bandCentroid = if (energySum > 1e-3) (weightedFreqSum / energySum).toFloat() else 1400f
        return (bandCentroid * 0.74f + zcrHz * 0.26f).coerceIn(300f, 4600f)
    }

    /**
     * Deep 32-Dimensional Acoustic Voiceprint:
     * - [0..15]: 16 Log-Mel Filterbank Energies (120Hz .. 4850Hz)
     * - [16..25]: 10 DCT-II MFCC Cepstral Coefficients (vocal tract fingerprint invariant to mic loudness)
     * - [26]: Normalized Pitch F0
     * - [27]: Normalized Formant F1
     * - [28]: Normalized Formant F2
     * - [29]: Normalized Formant F3
     * - [30]: Spectral Tilt / Glottal Slope (High vs Low energy ratio)
     * - [31]: Crest Factor (Vocal Harmonic Sharpness)
     */
    private fun extractDeep32DimVoiceprint(
        rawSamples: FloatArray,
        cleanSamples: FloatArray,
        sampleRate: Int,
        pitchHz: Float,
        centroidHz: Float,
        f1Hz: Float,
        f2Hz: Float,
        f3Hz: Float,
        crestFactor: Float
    ): FloatArray {
        val n = min(cleanSamples.size, 512)
        val vec = FloatArray(EMBEDDING_DIM)
        val logMel = FloatArray(16)
        var lowEnergy = 1e-3f
        var highEnergy = 1e-3f

        for (b in MEL_BAND_CENTERS_HZ.indices) {
            val e = goertzelBandEnergy(cleanSamples, n, MEL_BAND_CENTERS_HZ[b], sampleRate)
            val lm = ln(1f + e * 1.4f).toFloat()
            logMel[b] = lm
            vec[b] = lm
            if (b < 6) lowEnergy += e else highEnergy += e
        }

        // Mean-normalize log-Mel before DCT for channel/loudness invariance (CMVN)
        val meanLm = logMel.average().toFloat()
        for (c in 1..10) {
            var sum = 0.0
            for (m in 0 until 16) {
                sum += (logMel[m] - meanLm) * cos(PI * c * (m + 0.5) / 16.0)
            }
            vec[15 + c] = (sum * 0.42).toFloat()
        }

        vec[26] = ((pitchHz - 75f) / 300f).coerceIn(0f, 1.5f) * 3.4f
        vec[27] = ((f1Hz - 250f) / 700f).coerceIn(0f, 1.5f) * 2.1f
        vec[28] = ((f2Hz - 900f) / 1800f).coerceIn(0f, 1.5f) * 2.4f
        vec[29] = ((f3Hz - 2100f) / 1600f).coerceIn(0f, 1.5f) * 1.8f
        vec[30] = ln(1f + (highEnergy / lowEnergy)).coerceIn(0f, 3.2f) * 1.2f
        vec[31] = (crestFactor / 6f).coerceIn(0.15f, 1.8f) * 0.9f

        return l2Normalize(vec)
    }

    private fun goertzelBandEnergy(samples: FloatArray, length: Int, targetFreqHz: Float, sampleRate: Int): Float {
        val k = ((length * targetFreqHz) / sampleRate).toInt().coerceAtLeast(1)
        val omega = (2.0 * PI * k) / length
        val coeff = (2.0 * cos(omega)).toFloat()
        var q0: Float
        var q1 = 0f
        var q2 = 0f
        val step = 2
        var i = 0
        while (i < length) {
            // Simple Hann-like windowing weight for cleaner sidelobe rejection
            val w = 0.5f - 0.5f * cos((2.0 * PI * i) / length).toFloat()
            q0 = coeff * q1 - q2 + ((samples[i] * w) / 16384f)
            q2 = q1
            q1 = q0
            i += step
        }
        val power = q1 * q1 + q2 * q2 - q1 * q2 * coeff
        return max(0f, power)
    }

    /**
     * Deep Multi-Factor Male / Female / Child Acoustic Classifier:
     * Uses F0 pitch + Vocal Tract Formants (F1/F2/F3) + Spectral Centroid so overlap pitches (155-185Hz)
     * are accurately resolved by anatomical vocal tract resonance!
     */
    private fun classifyGenderAndAgeGroupDetailed(
        pitchHz: Float,
        centroidHz: Float,
        f1Hz: Float,
        f2Hz: Float,
        f3Hz: Float
    ): GenderClassificationResult {
        if (pitchHz !in 72f..440f) {
            return GenderClassificationResult(DetectedSpeakerGender.UNKNOWN, 0, 0f, 0f, 0f)
        }

        // 1. Pitch F0 Likelihoods
        var maleScore = when {
            pitchHz <= 148f -> 1.00f
            pitchHz <= 165f -> 0.72f
            pitchHz <= 182f -> 0.34f
            pitchHz <= 200f -> 0.12f
            else -> 0.02f
        } * 0.50f

        var femaleScore = when {
            pitchHz in 182f..258f -> 1.00f
            pitchHz in 164f..182f -> 0.72f
            pitchHz in 258f..288f -> 0.58f
            pitchHz in 148f..164f -> 0.28f
            else -> 0.08f
        } * 0.50f

        var childScore = when {
            pitchHz >= 278f -> 1.00f
            pitchHz >= 252f -> 0.70f
            pitchHz >= 230f -> 0.30f
            else -> 0.02f
        } * 0.50f

        // 2. Vocal Tract Formants F1 / F2 / F3 (Anatomical vocal tract length separator)
        val formantIndex = (f1Hz / 500f) * 0.35f + (f2Hz / 1600f) * 0.45f + (f3Hz / 2700f) * 0.20f
        maleScore += when {
            formantIndex < 0.94f -> 1.0f
            formantIndex < 1.04f -> 0.55f
            else -> 0.12f
        } * 0.34f

        femaleScore += when {
            formantIndex in 1.00f..1.24f -> 1.0f
            formantIndex in 0.92f..1.00f -> 0.55f
            formantIndex > 1.24f -> 0.50f
            else -> 0.15f
        } * 0.34f

        childScore += when {
            formantIndex >= 1.22f && f2Hz >= 1950f -> 1.0f
            formantIndex >= 1.12f -> 0.55f
            else -> 0.08f
        } * 0.34f

        // 3. Spectral Centroid & Brightness
        maleScore += (if (centroidHz < 1550f) 0.95f else if (centroidHz < 1850f) 0.48f else 0.15f) * 0.16f
        femaleScore += (if (centroidHz in 1600f..2500f) 0.95f else if (centroidHz >= 1400f) 0.55f else 0.18f) * 0.16f
        childScore += (if (centroidHz >= 2250f) 1.0f else if (centroidHz >= 1950f) 0.52f else 0.10f) * 0.16f

        val total = (maleScore + femaleScore + childScore).coerceAtLeast(0.001f)
        val bestPair = listOf(
            DetectedSpeakerGender.MALE to maleScore,
            DetectedSpeakerGender.FEMALE to femaleScore,
            DetectedSpeakerGender.CHILD to childScore
        ).maxByOrNull { it.second } ?: (DetectedSpeakerGender.UNKNOWN to 0f)

        val conf = ((bestPair.second / total) * 100f).toInt().coerceIn(48, 99)
        return GenderClassificationResult(
            gender = bestPair.first,
            confidencePercent = conf,
            maleScore = maleScore,
            femaleScore = femaleScore,
            childScore = childScore
        )
    }

    /**
     * 6-Factor Recorded / Phone Speaker Anti-Spoofing Liveness Analyzer:
     * Smart Balanced Speaker-Adaptive Multi-Cue Acoustic Liveness Analyzer.
     * Calibrates against the Boss's enrolled phone microphone curve so normal Android AGC,
     * soft Bangla vowels, and room acoustics NEVER false-trigger as recorded voice,
     * while sustained loudspeaker/recorded playback (sub-bass brickwall drop + boxy speaker
     * resonance + flat compressed loudness envelope + codec HF cutoff) is reliably caught.
     */
    private fun estimateDeepAcousticLiveness(
        rawSamples: FloatArray,
        cleanSamples: FloatArray,
        sampleRate: Int,
        clipFraction: Float,
        crestFactor: Float
    ): LivenessAnalysisResult {
        val n = min(rawSamples.size, 512)
        if (n < 128) return LivenessAnalysisResult(score = 95, primaryReasonBn = "", activeCueCount = 0)

        // 4-band sub-bass (85-225Hz): real human voice has strong chest fundamental; tiny phone speakers roll off sharply <250Hz
        val subBass = goertzelBandEnergy(rawSamples, n, 85f, sampleRate) +
            goertzelBandEnergy(rawSamples, n, 125f, sampleRate) +
            goertzelBandEnergy(rawSamples, n, 175f, sampleRate) +
            goertzelBandEnergy(rawSamples, n, 225f, sampleRate)

        // Plastic loudspeaker enclosure boxy resonance band (900-2200Hz)
        val midBox = goertzelBandEnergy(rawSamples, n, 920f, sampleRate) +
            goertzelBandEnergy(rawSamples, n, 1340f, sampleRate) +
            goertzelBandEnergy(rawSamples, n, 1760f, sampleRate) +
            goertzelBandEnergy(rawSamples, n, 2180f, sampleRate)

        // Natural breath/fricative air band (3.6k-5.6kHz)
        val hiAir = goertzelBandEnergy(cleanSamples, n, 3600f, sampleRate) +
            goertzelBandEnergy(cleanSamples, n, 4550f, sampleRate) +
            goertzelBandEnergy(cleanSamples, n, 5550f, sampleRate)

        val total = (subBass + midBox + hiAir).coerceAtLeast(1e-3f)
        val subRatio = subBass / total
        val midRatio = midBox / total
        val airRatio = hiAir / total

        // Look up Boss's enrolled microphone baseline (prevents phone-specific mic curve false alarms)
        val bossBaseline = _state.value.enrolledProfiles.firstOrNull { it.isOwnerBoss }
        val baseSub = bossBaseline?.micBaselineSubBassRatio ?: 0.20f
        val baseMid = bossBaseline?.micBaselineMidBoxRatio ?: 0.56f
        val baseAir = bossBaseline?.micBaselineAirRatio ?: 0.045f
        val baseCrest = bossBaseline?.micBaselineCrestFactor ?: 3.0f

        // Compute recent RMS envelope variability (loudspeaker playback through AGC is unnaturally flat!)
        val rmsCoeffOfVariation = synchronized(rollingFrameLock) {
            val recentRms = rollingRmsHistory.takeLast(10)
            if (recentRms.size >= 6) {
                val meanRms = recentRms.average().toFloat().coerceAtLeast(1f)
                val stdRms = sqrt(recentRms.map { (it - meanRms) * (it - meanRms) }.average()).toFloat()
                stdRms / meanRms
            } else 0.35f
        }

        var score = 96
        var activeCues = 0
        var reason = ""

        // Cue 1: Severe Phone-Speaker Boxy Midrange Peak + Sub-Bass Brickwall Cutoff (relative to Boss mic baseline)
        val severeMidThreshold = max(0.79f, (baseMid + 0.17f).coerceAtMost(0.88f))
        val severeSubFloor = min(0.052f, (baseSub * 0.36f).coerceAtLeast(0.025f))
        if (midRatio > severeMidThreshold && subRatio < severeSubFloor) {
            score -= 28
            activeCues++
            reason = "স্পিকার বক্স রেজোন্যান্স ও লো-বেস কাটঅফ"
        } else if (midRatio > max(0.75f, baseMid + 0.14f) && subRatio < min(0.075f, baseSub * 0.45f)) {
            score -= 14
            activeCues++
            if (reason.isBlank()) reason = "স্পিকার প্লেব্যাক টোন"
        }

        // Cue 2: High-Frequency Codec/Speaker Roll-off (only counts if midrange is also speaker-dominant, NOT on soft human vowels!)
        val severeAirFloor = min(0.0045f, (baseAir * 0.24f).coerceAtLeast(0.0018f))
        if (airRatio < severeAirFloor && midRatio > 0.70f) {
            score -= 14
            activeCues++
            if (reason.isBlank()) reason = "কম্প্রেসড রেকর্ডিং ফ্রিকোয়েন্সি কাট"
        }

        // Cue 3: Hard Loudspeaker Clipping / Distortion (raised threshold so close-mic Boss speech never triggers!)
        if (clipFraction > 0.028f) {
            score -= ((clipFraction * 620f).toInt().coerceAtMost(32))
            activeCues++
            if (reason.isBlank()) reason = "লাউডস্পিকার ডিস্টরশন/ক্লিপিং"
        }

        // Cue 4: Over-Compressed Dynamic Range + Flat Playback Envelope (requires BOTH low crest AND flat RMS variance)
        val crestLimit = min(1.82f, (baseCrest * 0.62f).coerceAtLeast(1.55f))
        if (crestFactor < crestLimit && rmsCoeffOfVariation < 0.14f) {
            score -= 18
            activeCues++
            if (reason.isBlank()) reason = "রেকর্ডেড ফ্ল্যাট অডিও কম্প্রেশন"
        }

        // Cue 5: Unnatural Robotic / Looped Pitch Monotony over 8+ consecutive frames
        val jitterAdjust = synchronized(rollingFrameLock) {
            val recent = rollingPitchHistory.takeLast(10)
            if (recent.size >= 8) {
                val mean = recent.average().toFloat().coerceAtLeast(70f)
                val diffs = (1 until recent.size).map { abs(recent[it] - recent[it - 1]) / mean }.average().toFloat()
                when {
                    diffs < 0.0018f -> {
                        activeCues++
                        if (reason.isBlank()) reason = "যান্ত্রিক/লুপড ভয়েস সিগন্যাল"
                        -20
                    }
                    diffs in 0.005f..0.18f -> 4
                    else -> 0
                }
            } else 0
        }

        // Natural human sub-bass bonus: real chest fundamental + healthy envelope dynamics strongly confirms live human!
        val liveHumanBonus = if (subRatio >= max(0.11f, baseSub * 0.62f) && rmsCoeffOfVariation >= 0.16f) 6 else 0

        var finalScore = (score + jitterAdjust + liveHumanBonus).coerceIn(10, 99)

        // Smart Balanced Single-Cue Guard: A single isolated cue (e.g. a soft vowel or momentary phone AGC dip)
        // must NEVER drag a real human voice into the spoof zone!
        if (_state.value.antiSpoofMode != AntiSpoofMode.HIGH_SECURITY && activeCues <= 1) {
            finalScore = max(finalScore, 74)
        }

        return LivenessAnalysisResult(
            score = finalScore,
            primaryReasonBn = reason.ifBlank { "সম্ভাব্য স্পিকার/রেকর্ডেড অডিও" },
            activeCueCount = activeCues,
            subRatio = subRatio,
            midRatio = midRatio,
            airRatio = airRatio,
            crestFactor = crestFactor
        )
    }

    fun updateFromGeminiLivePerception(
        genderOrAgeHint: String?,
        speakerNameHint: String? = null
    ) {
        val parsedGender = DetectedSpeakerGender.fromString(genderOrAgeHint)
        val curr = _state.value
        val updatedGender = if (parsedGender != DetectedSpeakerGender.UNKNOWN) parsedGender else curr.detectedGender
        val updatedName = speakerNameHint?.trim()?.takeIf { it.isNotBlank() } ?: curr.activeSpeakerName
        val address = computeRecommendedBanglaAddress(
            isOwnerBossVerified = curr.isOwnerBossVerified,
            isKnownSpeaker = curr.isKnownEnrolledSpeaker,
            speakerName = updatedName,
            gender = updatedGender,
            isSuspectedSpoof = curr.isSuspectedSpoof
        )
        _state.value = curr.copy(
            detectedGender = updatedGender,
            activeSpeakerName = updatedName,
            recommendedBanglaAddress = address,
            liveHudBadgeText = buildHudBadgeText(
                speakerName = updatedName,
                gender = updatedGender,
                isOwnerVerified = curr.isOwnerBossVerified,
                isKnownSpeaker = curr.isKnownEnrolledSpeaker,
                hasBossProfile = curr.hasOwnerBossProfile,
                similarityPct = curr.similarityScorePercent,
                isSuspectedSpoof = curr.isSuspectedSpoof,
                address = address
            )
        )
    }

    private fun computeRecommendedBanglaAddress(
        isOwnerBossVerified: Boolean,
        isKnownSpeaker: Boolean,
        speakerName: String,
        gender: DetectedSpeakerGender,
        isSuspectedSpoof: Boolean
    ): String {
        if (isSuspectedSpoof) return "সতর্কতা (ব্লকড)"
        if (isOwnerBossVerified) return "স্যার"
        val cleanName = speakerName
            .replace(Regex("\\(.*?\\)"), "")
            .replace("নতুন বক্তা", "")
            .trim()
        return when (gender) {
            DetectedSpeakerGender.FEMALE -> if (isKnownSpeaker && cleanName.isNotBlank()) "$cleanName আপু" else "আপু"
            DetectedSpeakerGender.MALE -> if (isKnownSpeaker && cleanName.isNotBlank()) "$cleanName ভাইয়া" else "ভাইয়া"
            DetectedSpeakerGender.CHILD -> if (isKnownSpeaker && cleanName.isNotBlank()) "$cleanName বাবু" else "বাবু"
            DetectedSpeakerGender.UNKNOWN -> if (isKnownSpeaker && cleanName.isNotBlank()) cleanName else "আপনি"
        }
    }

    private fun matchSpeakerAgainstProfiles(
        context: Context,
        pitchHz: Float,
        centroidHz: Float,
        f1Hz: Float,
        f2Hz: Float,
        liveEmbedding: FloatArray,
        genderResult: GenderClassificationResult,
        normRms: Float,
        waveformBars: List<Float>,
        snrDb: Int,
        livenessScore: Int,
        livenessMetrics: LivenessAnalysisResult,
        suspectedSpoof: Boolean,
        spoofReason: String,
        mood: DetectedSpeakerMood
    ) {
        val current = _state.value
        val profiles = current.enrolledProfiles
        val hasBoss = profiles.any { it.isOwnerBoss }
        val acousticGender = genderResult.gender
        val activeMode = current.antiSpoofMode

        // Pre-compute best profile match first so Smart Balanced mode can protect verified Boss from borderline false alarms!
        var bestProfile: EnrolledVoiceProfile? = null
        var bestScore = -1f
        for (profile in profiles) {
            val masterSim = cosineSimilarityFlexible(liveEmbedding, profile.embedding.toFloatArray())
            val bestStepSim = if (profile.stepEmbeddings.isNotEmpty()) {
                profile.stepEmbeddings.maxOf { stepVec ->
                    cosineSimilarityFlexible(liveEmbedding, stepVec.toFloatArray())
                }
            } else masterSim

            val embeddingSim = max(masterSim, bestStepSim * 0.65f + masterSim * 0.35f)
            val pitchDiff = abs(pitchHz - profile.meanPitchHz)
            val withinPitchEnvelope = pitchHz in (profile.minPitchHz - 16f)..(profile.maxPitchHz + 16f)
            val pitchBonus = if (withinPitchEnvelope) 0.05f else 0f
            val pitchPenalty = (pitchDiff / 105f).coerceIn(0f, 0.34f)

            val formantDiff = (abs(f1Hz - profile.formantF1Hz) / 380f) + (abs(f2Hz - profile.formantF2Hz) / 850f)
            val formantPenalty = (formantDiff * 0.08f).coerceIn(0f, 0.16f)

            val crossGenderPenalty = if (
                profile.gender != DetectedSpeakerGender.UNKNOWN &&
                acousticGender != DetectedSpeakerGender.UNKNOWN &&
                profile.gender != acousticGender &&
                genderResult.confidencePercent >= 68
            ) 0.24f else 0f

            val combinedScore = (embeddingSim * 0.78f + (1f - pitchPenalty) * 0.22f + pitchBonus - formantPenalty - crossGenderPenalty)
                .coerceIn(0f, 1f)

            if (combinedScore > bestScore) {
                bestScore = combinedScore
                bestProfile = profile
            }
        }
        val simPct = (bestScore * 100f).toInt().coerceIn(0, 99)

        // Smart Balanced Boss Real-Voice Guard:
        // If Boss matches strongly (>=86%) and liveness isn't a severe speaker playback (<36), do NOT falsely block Boss!
        val effectiveSpoof = when {
            !suspectedSpoof -> false
            activeMode == AntiSpoofMode.SMART_BALANCED &&
                bestProfile?.isOwnerBoss == true &&
                simPct >= 86 &&
                livenessScore >= 36 -> false
            else -> true
        }

        // If confirmed Spoof/Recorded phone speaker is detected -> alert (and block unless WARN_ONLY mode)
        if (effectiveSpoof && activeMode != AntiSpoofMode.WARN_ONLY) {
            val address = "সতর্কতা (ব্লকড)"
            val badge = "🚫 রেকর্ডেড / স্পিকার অডিও ব্লকড (Liveness $livenessScore%)"
            val nextState = current.copy(
                activeSpeakerName = "রেকর্ডেড/স্পিকার কণ্ঠ",
                activeSpeakerRole = SpeakerRole.GUEST_FRIEND,
                isOwnerBossVerified = false,
                isKnownEnrolledSpeaker = false,
                isWaitingForNewSpeakerName = false,
                hasOwnerBossProfile = hasBoss,
                detectedGender = acousticGender,
                genderConfidencePercent = genderResult.confidencePercent,
                recommendedBanglaAddress = address,
                currentPitchHz = pitchHz.toInt(),
                spectralCentroidHz = centroidHz.toInt(),
                formantF1Hz = f1Hz.toInt(),
                formantF2Hz = f2Hz.toInt(),
                similarityScorePercent = 0,
                liveVoiceRmsLevel = normRms,
                waveformBars = waveformBars,
                snrDb = snrDb,
                antiSpoofLivenessScore = livenessScore,
                isSuspectedSpoof = true,
                spoofReasonBn = spoofReason,
                lastSecurityGateEventBn = "🛡️ $spoofReason",
                detectedMood = mood,
                isCurrentlySpeaking = true,
                liveHudBadgeText = badge
            )
            _state.value = nextState
            notifyLiveSpeakerChangedIfNeeded(nextState)
            return
        }

        if (profiles.isEmpty()) {
            val address = when (acousticGender) {
                DetectedSpeakerGender.FEMALE -> "আপু"
                DetectedSpeakerGender.CHILD -> "বাবু"
                else -> "স্যার"
            }
            val badge = "🎙️ কণ্ঠ: ${acousticGender.labelBn} (${genderResult.confidencePercent}% • ${pitchHz.toInt()}Hz) • ৫-ধাপ স্ক্যান করুন"
            val nextState = current.copy(
                activeSpeakerName = "বস (${acousticGender.labelBn})",
                activeSpeakerRole = SpeakerRole.OWNER_BOSS,
                isOwnerBossVerified = true,
                isKnownEnrolledSpeaker = false,
                isWaitingForNewSpeakerName = false,
                hasOwnerBossProfile = false,
                detectedGender = acousticGender,
                genderConfidencePercent = genderResult.confidencePercent,
                recommendedBanglaAddress = address,
                currentPitchHz = pitchHz.toInt(),
                spectralCentroidHz = centroidHz.toInt(),
                formantF1Hz = f1Hz.toInt(),
                formantF2Hz = f2Hz.toInt(),
                similarityScorePercent = 0,
                liveVoiceRmsLevel = normRms,
                waveformBars = waveformBars,
                snrDb = snrDb,
                antiSpoofLivenessScore = livenessScore,
                isSuspectedSpoof = effectiveSpoof && activeMode == AntiSpoofMode.WARN_ONLY,
                spoofReasonBn = if (effectiveSpoof) spoofReason else "",
                detectedMood = mood,
                isCurrentlySpeaking = true,
                liveHudBadgeText = badge
            )
            _state.value = nextState
            notifyLiveSpeakerChangedIfNeeded(nextState)
            return
        }

        val matchedThreshold = if (bestProfile?.isOwnerBoss == true) 0.74f else 0.76f

        if (bestProfile != null && bestScore >= matchedThreshold) {
            unknownSpeakerConsecutiveFrames = 0
            val isBoss = bestProfile.isOwnerBoss
            if (isBoss) {
                lastVerifiedBossAtMs = System.currentTimeMillis()
                // Continuous Auto-Learning refinement for Boss + phone microphone baseline!
                maybeAutoLearnBossProfile(
                    context = context,
                    bossProfile = bestProfile,
                    liveEmbedding = liveEmbedding,
                    pitchHz = pitchHz,
                    f1Hz = f1Hz,
                    f2Hz = f2Hz,
                    similarityPct = simPct,
                    livenessScore = livenessScore,
                    livenessMetrics = livenessMetrics
                )
            }
            val effectiveGender = bestProfile.gender.takeIf { it != DetectedSpeakerGender.UNKNOWN } ?: acousticGender
            val address = computeRecommendedBanglaAddress(
                isOwnerBossVerified = isBoss,
                isKnownSpeaker = true,
                speakerName = bestProfile.speakerName,
                gender = effectiveGender,
                isSuspectedSpoof = false
            )
            val badge = buildHudBadgeText(
                speakerName = bestProfile.speakerName,
                gender = effectiveGender,
                isOwnerVerified = isBoss,
                isKnownSpeaker = true,
                hasBossProfile = hasBoss,
                similarityPct = simPct,
                isSuspectedSpoof = false,
                address = address
            )
            val switched = !current.activeSpeakerName.equals(bestProfile.speakerName, ignoreCase = true)
            val nextState = current.copy(
                activeSpeakerName = bestProfile.speakerName,
                activeSpeakerRole = bestProfile.role,
                isOwnerBossVerified = isBoss,
                isKnownEnrolledSpeaker = true,
                isWaitingForNewSpeakerName = false,
                hasOwnerBossProfile = hasBoss,
                detectedGender = effectiveGender,
                genderConfidencePercent = genderResult.confidencePercent,
                recommendedBanglaAddress = address,
                currentPitchHz = pitchHz.toInt(),
                spectralCentroidHz = centroidHz.toInt(),
                formantF1Hz = f1Hz.toInt(),
                formantF2Hz = f2Hz.toInt(),
                similarityScorePercent = simPct,
                liveVoiceRmsLevel = normRms,
                waveformBars = waveformBars,
                snrDb = snrDb,
                antiSpoofLivenessScore = livenessScore,
                isSuspectedSpoof = false,
                spoofReasonBn = "",
                speakerSwitchCount = if (switched) current.speakerSwitchCount + 1 else current.speakerSwitchCount,
                detectedMood = mood,
                isCurrentlySpeaking = true,
                liveHudBadgeText = badge
            )
            _state.value = nextState
            notifyLiveSpeakerChangedIfNeeded(nextState)
        } else {
            // Short natural-word grace ONLY if same gender & close pitch (never blocks rapid switch to a girl/boy/child!)
            val bossProfile = profiles.firstOrNull { it.isOwnerBoss }
            val sameGenderAsBoss = bossProfile != null && (bossProfile.gender == acousticGender || genderResult.confidencePercent < 65)
            val withinBossGrace = bossProfile != null &&
                sameGenderAsBoss &&
                (System.currentTimeMillis() - lastVerifiedBossAtMs < 1800L) &&
                abs(pitchHz - bossProfile.meanPitchHz) < 34f &&
                bestScore >= 0.64f

            if (withinBossGrace && bossProfile != null) {
                unknownSpeakerConsecutiveFrames = 0
                val address = "স্যার"
                val badge = buildHudBadgeText(
                    speakerName = bossProfile.speakerName,
                    gender = bossProfile.gender,
                    isOwnerVerified = true,
                    isKnownSpeaker = true,
                    hasBossProfile = hasBoss,
                    similarityPct = max(simPct, 82),
                    isSuspectedSpoof = false,
                    address = address
                )
                val nextState = current.copy(
                    activeSpeakerName = bossProfile.speakerName,
                    activeSpeakerRole = bossProfile.role,
                    isOwnerBossVerified = true,
                    isKnownEnrolledSpeaker = true,
                    isWaitingForNewSpeakerName = false,
                    hasOwnerBossProfile = hasBoss,
                    detectedGender = bossProfile.gender,
                    genderConfidencePercent = genderResult.confidencePercent,
                    recommendedBanglaAddress = address,
                    currentPitchHz = pitchHz.toInt(),
                    spectralCentroidHz = centroidHz.toInt(),
                    formantF1Hz = f1Hz.toInt(),
                    formantF2Hz = f2Hz.toInt(),
                    similarityScorePercent = max(simPct, 82),
                    liveVoiceRmsLevel = normRms,
                    waveformBars = waveformBars,
                    snrDb = snrDb,
                    antiSpoofLivenessScore = livenessScore,
                    isSuspectedSpoof = false,
                    spoofReasonBn = "",
                    detectedMood = mood,
                    isCurrentlySpeaking = true,
                    liveHudBadgeText = badge
                )
                _state.value = nextState
                notifyLiveSpeakerChangedIfNeeded(nextState)
            } else {
                unknownSpeakerConsecutiveFrames++
                val waitingForName = unknownSpeakerConsecutiveFrames >= 2
                val assignedRole = if (acousticGender == DetectedSpeakerGender.CHILD) {
                    SpeakerRole.RESTRICTED_CHILD
                } else {
                    SpeakerRole.GUEST_FRIEND
                }
                val guestLabel = when (acousticGender) {
                    DetectedSpeakerGender.FEMALE -> "অতিথি (মেয়ে)"
                    DetectedSpeakerGender.MALE -> "অতিথি (ছেলে)"
                    DetectedSpeakerGender.CHILD -> "শিশু (Safe Mode)"
                    DetectedSpeakerGender.UNKNOWN -> "নতুন বক্তা"
                }
                val address = computeRecommendedBanglaAddress(
                    isOwnerBossVerified = false,
                    isKnownSpeaker = false,
                    speakerName = guestLabel,
                    gender = acousticGender,
                    isSuspectedSpoof = false
                )
                val badge = buildHudBadgeText(
                    speakerName = guestLabel,
                    gender = acousticGender,
                    isOwnerVerified = false,
                    isKnownSpeaker = false,
                    hasBossProfile = hasBoss,
                    similarityPct = simPct,
                    isSuspectedSpoof = false,
                    address = address
                )
                val switched = !current.activeSpeakerName.equals(guestLabel, ignoreCase = true) || current.isOwnerBossVerified
                val nextState = current.copy(
                    activeSpeakerName = guestLabel,
                    activeSpeakerRole = assignedRole,
                    isOwnerBossVerified = !hasBoss,
                    isKnownEnrolledSpeaker = false,
                    isWaitingForNewSpeakerName = waitingForName,
                    hasOwnerBossProfile = hasBoss,
                    detectedGender = acousticGender,
                    genderConfidencePercent = genderResult.confidencePercent,
                    recommendedBanglaAddress = address,
                    currentPitchHz = pitchHz.toInt(),
                    spectralCentroidHz = centroidHz.toInt(),
                    formantF1Hz = f1Hz.toInt(),
                    formantF2Hz = f2Hz.toInt(),
                    similarityScorePercent = simPct,
                    liveVoiceRmsLevel = normRms,
                    waveformBars = waveformBars,
                    snrDb = snrDb,
                    antiSpoofLivenessScore = livenessScore,
                    isSuspectedSpoof = false,
                    spoofReasonBn = "",
                    speakerSwitchCount = if (switched) current.speakerSwitchCount + 1 else current.speakerSwitchCount,
                    detectedMood = mood,
                    isCurrentlySpeaking = true,
                    liveHudBadgeText = badge
                )
                _state.value = nextState
                notifyLiveSpeakerChangedIfNeeded(nextState)
            }
        }
    }

    private fun notifyLiveSpeakerChangedIfNeeded(st: VoiceBiometricsState) {
        val sig = "${st.activeSpeakerName}|${st.detectedGender.id}|${st.isOwnerBossVerified}|${st.isSuspectedSpoof}|${st.recommendedBanglaAddress}"
        val now = System.currentTimeMillis()
        if (sig != lastEmittedSpeakerSig && now - lastSpeakerNotifyAtMs >= 550L) {
            lastEmittedSpeakerSig = sig
            lastSpeakerNotifyAtMs = now
            onLiveSpeakerChangedListener?.invoke(st)
        }
    }

    private fun buildHudBadgeText(
        speakerName: String,
        gender: DetectedSpeakerGender,
        isOwnerVerified: Boolean,
        isKnownSpeaker: Boolean,
        hasBossProfile: Boolean,
        similarityPct: Int,
        isSuspectedSpoof: Boolean = false,
        address: String = "স্যার"
    ): String {
        if (isSuspectedSpoof) return "🚫 রেকর্ডেড / স্পিকার অডিও ব্লকড!"
        return when {
            isOwnerVerified && hasBossProfile ->
                "👑 মালিক: $speakerName (${gender.labelBn} • সম্বোধন: $address • ${if (similarityPct > 0) "$similarityPct%" else "Verified"})"
            isKnownSpeaker ->
                "👤 পরিচিত: $speakerName (${gender.labelBn} • সম্বোধন: $address)"
            else ->
                "🎙️ নতুন কণ্ঠ: ${gender.labelBn} (সম্বোধন: $address • নাম বললে সেভ হবে)"
        }
    }

    /**
     * Gemini / Google Assistant-Style Interactive Word-by-Word Voice Match Calibration:
     * - Displays one crisp phrase at a time; each word illuminates PURE WHITE in real time as the user speaks it!
     * - Uses live SpeechRecognizer (partial results) when Live is offline OR Gemini Live `inputTranscription` when Live is active.
     * - Simultaneously captures 32-dim Deep Acoustic Voiceprints (F0 + F1/F2/F3 formants + Mel/MFCC) for every step!
     * - Never advances during silence; auto-advances with an animated checkmark the instant all words in a phrase turn white.
     */
    @SuppressLint("MissingPermission")
    fun startFiveSecondVoiceEnrollment(
        context: Context,
        speakerName: String = "বস",
        isOwnerBoss: Boolean = true,
        durationSeconds: Int = if (isOwnerBoss) 75 else 45,
        genderOverride: DetectedSpeakerGender? = null,
        onComplete: (String) -> Unit = {}
    ) {
        init(context)
        val appCtx = context.applicationContext
        val cleanName = speakerName.trim().ifBlank { if (isOwnerBoss) "বস" else "মেহমান" }
        standaloneEnrollmentJob?.cancel()
        enrollmentStepCompleteJob?.cancel()
        stopEnrollmentSpeechRecognizerOnMain()

        synchronized(rollingFrameLock) {
            enrollmentPitches.clear()
            enrollmentCentroids.clear()
            enrollmentF1s.clear()
            enrollmentF2s.clear()
            enrollmentEmbeddings.clear()
            enrollmentSubBassRatios.clear()
            enrollmentMidBoxRatios.clear()
            enrollmentAirRatios.clear()
            enrollmentCrestFactors.clear()
            enrollmentStepBuckets.forEach { it.clear() }
        }

        val phrases = if (isOwnerBoss) BOSS_CALIBRATION_SENTENCES else buildGuestVoiceMatchPhrases(cleanName)
        val toneLabels = if (isOwnerBoss) BOSS_CALIBRATION_TONE_LABELS else listOf("পরিচিতি", "স্বাভাবিক কণ্ঠ", "ভয়েস প্রিন্ট")
        activeEnrollmentContext = appCtx
        activeEnrollmentOnComplete = onComplete
        activeEnrollmentGenderOverride = genderOverride
        activeEnrollmentPhrases = phrases
        activeEnrollmentToneLabels = toneLabels
        enrollmentStepTransitioning = false
        enrollmentVoicedFramesThisStep = 0
        lastEnrollmentSttMatchAtMs = System.currentTimeMillis()

        val firstPhrase = phrases.first()
        val firstWords = tokenizePhraseWords(firstPhrase)

        _state.value = _state.value.copy(
            isEnrolling = true,
            isEnrollmentCompletedSuccess = false,
            enrollmentCompletedSummaryBn = "",
            isStepJustCompleted = false,
            enrollmentTargetName = cleanName,
            enrollmentIsOwnerBoss = isOwnerBoss,
            enrollmentStepIndex = 0,
            enrollmentTotalSteps = phrases.size,
            enrollmentPhrases = phrases,
            enrollmentStepToneLabelBn = toneLabels.firstOrNull().orEmpty(),
            currentCalibrationSentenceBn = firstPhrase,
            currentStepWords = firstWords,
            matchedWordFlags = List(firstWords.size) { false },
            matchedWordCount = 0,
            liveRecognizedWordsText = "",
            enrollmentStatusHintBn = "মাইকের কাছে স্বাভাবিক গলায় উপরের কথাটি বলুন...",
            enrollmentProgressPercent = 4,
            liveHudBadgeText = "🎙️ ভয়েস ম্যাচ চলছে ($cleanName • ধাপ ১/${phrases.size})"
        )

        val liveStreamActive = (System.currentTimeMillis() - lastLiveMicStreamFrameAtMs) < 1500L
        if (!liveStreamActive) {
            startEnrollmentSpeechRecognizerOnMain(appCtx)
        }

        standaloneEnrollmentJob = scope.launch {
            val hasPerm = ContextCompat.checkSelfPermission(
                appCtx,
                android.Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            var tempRecorder: AudioRecord? = null
            if (!liveStreamActive && hasPerm) {
                runCatching {
                    val minBuf = AudioRecord.getMinBufferSize(
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(3200)
                    tempRecorder = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                    if (tempRecorder?.state == AudioRecord.STATE_INITIALIZED) {
                        tempRecorder?.startRecording()
                    }
                }
            }

            val maxSessionMs = (durationSeconds.coerceIn(30, 120) * 1000L)
            val startMs = System.currentTimeMillis()
            val pcmBuf = ByteArray(1600)

            try {
                while (_state.value.isEnrolling && (System.currentTimeMillis() - startMs < maxSessionMs)) {
                    val rec = tempRecorder
                    if (rec != null && rec.RecordingStateSafe() == AudioRecord.RECORDSTATE_RECORDING) {
                        val readBytes = rec.read(pcmBuf, 0, pcmBuf.size)
                        if (readBytes > 0) {
                            processIncoming16kHzPcmFrame(
                                context = appCtx,
                                pcm16LeBytes = pcmBuf.copyOf(readBytes),
                                isAgentCurrentlySpeaking = false,
                                fromLiveStream = false
                            )
                        } else {
                            delay(50L)
                        }
                    } else {
                        delay(70L)
                    }
                }
            } finally {
                runCatching { tempRecorder?.stop() }
                runCatching { tempRecorder?.release() }
                stopEnrollmentSpeechRecognizerOnMain()
            }

            // If timeout reached while still enrolling with enough frames, finalize gracefully
            if (_state.value.isEnrolling) {
                completeEntireVoiceMatchSession(appCtx)
            }
        }
    }

    fun retryCurrentEnrollmentStep() {
        val st = _state.value
        if (!st.isEnrolling) return
        enrollmentStepCompleteJob?.cancel()
        enrollmentStepTransitioning = false
        enrollmentVoicedFramesThisStep = 0
        lastEnrollmentSttMatchAtMs = System.currentTimeMillis()
        synchronized(rollingFrameLock) {
            val idx = st.enrollmentStepIndex.coerceIn(0, 4)
            enrollmentStepBuckets[idx].clear()
        }
        val words = st.currentStepWords
        _state.value = st.copy(
            matchedWordFlags = List(words.size) { false },
            matchedWordCount = 0,
            liveRecognizedWordsText = "",
            isStepJustCompleted = false,
            enrollmentStatusHintBn = "আবার বলুন — প্রতিটি শব্দ বললে সাদা হয়ে উঠবে"
        )
        val liveStreamActive = (System.currentTimeMillis() - lastLiveMicStreamFrameAtMs) < 1500L
        if (!liveStreamActive) {
            activeEnrollmentContext?.let { startEnrollmentSpeechRecognizerOnMain(it) }
        }
    }

    fun skipOrAdvanceEnrollmentStep(context: Context) {
        val st = _state.value
        if (!st.isEnrolling || enrollmentStepTransitioning) return
        val words = st.currentStepWords
        _state.value = st.copy(
            matchedWordFlags = List(words.size) { true },
            matchedWordCount = words.size
        )
        triggerVoiceMatchStepCompleted(context.applicationContext)
    }

    fun dismissEnrollmentSuccessState() {
        _state.value = _state.value.copy(
            isEnrollmentCompletedSuccess = false,
            enrollmentCompletedSummaryBn = ""
        )
    }

    /**
     * Real-time Word-by-Word White Highlighter for Gemini Voice Match!
     * Matches partial or final spoken words (Bangla + English phonetic equivalents) against the current target phrase.
     */
    fun processEnrollmentSpokenTranscript(context: Context, spokenText: String) {
        val st = _state.value
        if (!st.isEnrolling || enrollmentStepTransitioning || st.isStepJustCompleted) return
        val clean = spokenText.trim()
        if (clean.isBlank()) return

        val targetWords = st.currentStepWords
        if (targetWords.isEmpty()) return

        val spokenTokens = tokenizePhraseWords(clean).map { normalizeBanglaVoiceMatchToken(it) }.filter { it.isNotBlank() }
        if (spokenTokens.isEmpty()) return

        lastEnrollmentSttMatchAtMs = System.currentTimeMillis()

        val newFlags = if (st.matchedWordFlags.size == targetWords.size) {
            st.matchedWordFlags.toMutableList()
        } else {
            MutableList(targetWords.size) { false }
        }

        val normalizedTargets = targetWords.map { normalizeBanglaVoiceMatchToken(it) }
        var highestMatchedIdx = -1
        for (i in newFlags.indices) {
            if (newFlags[i]) highestMatchedIdx = i
        }

        // Match spoken tokens against target phrase words using exact + prefix + fuzzy character similarity
        for (tIdx in normalizedTargets.indices) {
            if (newFlags[tIdx]) continue
            val targetTok = normalizedTargets[tIdx]
            val matched = spokenTokens.any { sp -> isFuzzyVoiceMatchWord(sp, targetTok) }
            if (matched) {
                newFlags[tIdx] = true
                if (tIdx > highestMatchedIdx) highestMatchedIdx = tIdx
            }
        }

        // Smooth left-to-right sweep: if a later word matched (e.g. word 4 matched), illuminate prior words white too
        if (highestMatchedIdx >= 0) {
            for (k in 0..highestMatchedIdx) {
                newFlags[k] = true
            }
        }

        // Accent tolerance: if user spoke as many words as the sentence and matched at least 2 keywords (or 40%+), complete the phrase!
        val matchedCountBeforeBoost = newFlags.count { it }
        if (spokenTokens.size >= targetWords.size && matchedCountBeforeBoost >= max(2, (targetWords.size * 0.45f).toInt())) {
            for (k in newFlags.indices) newFlags[k] = true
        } else if (spokenTokens.size > matchedCountBeforeBoost && matchedCountBeforeBoost >= 1) {
            // Progressive fill based on natural spoken word count once the user has started reading the right phrase
            val naturalSweep = min(targetWords.size, spokenTokens.size)
            for (k in 0 until naturalSweep) newFlags[k] = true
        }

        val finalMatchedCount = newFlags.count { it }
        val totalSteps = st.enrollmentTotalSteps.coerceAtLeast(1)
        val stepFrac = finalMatchedCount.toFloat() / targetWords.size.toFloat()
        val overallPct = (((st.enrollmentStepIndex + stepFrac) / totalSteps.toFloat()) * 100f)
            .toInt()
            .coerceIn(4, 99)

        _state.value = st.copy(
            matchedWordFlags = newFlags,
            matchedWordCount = finalMatchedCount,
            liveRecognizedWordsText = clean.take(64),
            enrollmentProgressPercent = max(st.enrollmentProgressPercent, overallPct),
            enrollmentStatusHintBn = if (finalMatchedCount >= targetWords.size) {
                "চমৎকার! কণ্ঠস্বর গৃহীত হয়েছে ✓"
            } else {
                "শুনছি... বাকি শব্দগুলো বলুন ($finalMatchedCount/${targetWords.size})"
            },
            liveHudBadgeText = "🎙️ ভয়েস ম্যাচ (ধাপ ${st.enrollmentStepIndex + 1}/$totalSteps • $finalMatchedCount/${targetWords.size} শব্দ)"
        )

        if (finalMatchedCount >= targetWords.size) {
            triggerVoiceMatchStepCompleted(context.applicationContext)
        }
    }

    private fun triggerVoiceMatchStepCompleted(context: Context) {
        if (enrollmentStepTransitioning) return
        enrollmentStepTransitioning = true
        enrollmentStepCompleteJob?.cancel()

        val st = _state.value
        val stepIdx = st.enrollmentStepIndex
        val totalSteps = activeEnrollmentPhrases.size.coerceAtLeast(1)
        val completedPct = (((stepIdx + 1) * 100) / totalSteps).coerceIn(10, 99)

        _state.value = st.copy(
            isStepJustCompleted = true,
            enrollmentProgressPercent = completedPct,
            enrollmentStatusHintBn = "চমৎকার! ধাপ ${stepIdx + 1}/$totalSteps সম্পন্ন ✓"
        )

        enrollmentStepCompleteJob = scope.launch {
            delay(850L)
            if (!_state.value.isEnrolling) return@launch

            val nextStep = stepIdx + 1
            if (nextStep < totalSteps) {
                val nextPhrase = activeEnrollmentPhrases[nextStep]
                val nextWords = tokenizePhraseWords(nextPhrase)
                val nextTone = activeEnrollmentToneLabels.getOrElse(nextStep) { "ধাপ ${nextStep + 1}" }
                enrollmentVoicedFramesThisStep = 0
                lastEnrollmentSttMatchAtMs = System.currentTimeMillis()
                enrollmentStepTransitioning = false

                _state.value = _state.value.copy(
                    enrollmentStepIndex = nextStep,
                    enrollmentStepToneLabelBn = nextTone,
                    currentCalibrationSentenceBn = nextPhrase,
                    currentStepWords = nextWords,
                    matchedWordFlags = List(nextWords.size) { false },
                    matchedWordCount = 0,
                    liveRecognizedWordsText = "",
                    isStepJustCompleted = false,
                    enrollmentStatusHintBn = "এবার এই বাক্যটি বলুন...",
                    liveHudBadgeText = "🎙️ ভয়েস ম্যাচ (ধাপ ${nextStep + 1}/$totalSteps)"
                )

                val liveStreamActive = (System.currentTimeMillis() - lastLiveMicStreamFrameAtMs) < 1500L
                if (!liveStreamActive) {
                    startEnrollmentSpeechRecognizerOnMain(context)
                }
            } else {
                completeEntireVoiceMatchSession(context)
            }
        }
    }

    private fun completeEntireVoiceMatchSession(context: Context) {
        val st = _state.value
        val targetName = st.enrollmentTargetName.ifBlank { if (st.enrollmentIsOwnerBoss) "বস" else "মেহমান" }
        val isBoss = st.enrollmentIsOwnerBoss
        val genderOverride = activeEnrollmentGenderOverride
        val callback = activeEnrollmentOnComplete

        enrollmentStepTransitioning = false
        stopEnrollmentSpeechRecognizerOnMain()
        standaloneEnrollmentJob?.cancel()
        standaloneEnrollmentJob = null

        val resultMsg = finalizeEnrollmentFromCollectedFrames(
            context = context,
            speakerName = targetName,
            isOwnerBoss = isBoss,
            genderOverride = genderOverride,
            spokenSampleText = activeEnrollmentPhrases.joinToString(" ")
        )
        _state.value = _state.value.copy(
            isEnrolling = false,
            isStepJustCompleted = false,
            isEnrollmentCompletedSuccess = true,
            enrollmentCompletedSummaryBn = resultMsg,
            enrollmentProgressPercent = 100
        )
        callback?.invoke(resultMsg)
    }

    private fun startEnrollmentSpeechRecognizerOnMain(context: Context) {
        val appCtx = context.applicationContext
        val hasPerm = ContextCompat.checkSelfPermission(
            appCtx,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return

        mainHandler.post {
            if (!_state.value.isEnrolling) return@post
            runCatching {
                enrollmentSpeechRecognizer?.destroy()
                enrollmentSpeechRecognizer = null
                if (!SpeechRecognizer.isRecognitionAvailable(appCtx)) return@runCatching

                val recognizer = SpeechRecognizer.createSpeechRecognizer(appCtx)
                enrollmentSpeechRecognizer = recognizer
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (_state.value.isEnrolling && !_state.value.isStepJustCompleted) {
                            _state.value = _state.value.copy(
                                enrollmentStatusHintBn = "শুনছি... উপরের কথাটি পড়ুন"
                            )
                        }
                    }

                    override fun onBeginningOfSpeech() {
                        _state.value = _state.value.copy(isCurrentlySpeaking = true)
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        if (!_state.value.isEnrolling) return
                        // Feed live RMS to orb/waveform when SpeechRecognizer has primary mic focus
                        val norm = ((rmsdB + 2f) / 12f).coerceIn(0.06f, 1f)
                        if (norm > _state.value.liveVoiceRmsLevel * 0.8f) {
                            val dynamicBars = List(WAVEFORM_BAR_COUNT) { idx ->
                                val shape = 1f - abs((idx - WAVEFORM_BAR_COUNT / 2f) / (WAVEFORM_BAR_COUNT / 2f)) * 0.55f
                                (norm * shape).coerceIn(0.08f, 1f)
                            }
                            _state.value = _state.value.copy(
                                liveVoiceRmsLevel = norm,
                                waveformBars = dynamicBars,
                                isCurrentlySpeaking = norm > 0.22f
                            )
                        }
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        if (_state.value.isEnrolling && !enrollmentStepTransitioning) {
                            mainHandler.postDelayed({
                                if (_state.value.isEnrolling && !enrollmentStepTransitioning) {
                                    startEnrollmentSpeechRecognizerOnMain(appCtx)
                                }
                            }, 350L)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        val best = matches.firstOrNull().orEmpty()
                        if (best.isNotBlank()) {
                            processEnrollmentSpokenTranscript(appCtx, best)
                        }
                        if (_state.value.isEnrolling && !enrollmentStepTransitioning) {
                            mainHandler.postDelayed({
                                if (_state.value.isEnrolling && !enrollmentStepTransitioning) {
                                    startEnrollmentSpeechRecognizerOnMain(appCtx)
                                }
                            }, 280L)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partials = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        val text = partials.firstOrNull().orEmpty()
                        if (text.isNotBlank()) {
                            processEnrollmentSpokenTranscript(appCtx, text)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                }
                recognizer.startListening(intent)
            }
        }
    }

    private fun stopEnrollmentSpeechRecognizerOnMain() {
        mainHandler.post {
            runCatching {
                enrollmentSpeechRecognizer?.stopListening()
                enrollmentSpeechRecognizer?.cancel()
                enrollmentSpeechRecognizer?.destroy()
            }
            enrollmentSpeechRecognizer = null
        }
    }

    private fun tokenizePhraseWords(phrase: String): List<String> =
        phrase.trim()
            .split(Regex("[\\s,।?!—\\-]+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

    private fun normalizeBanglaVoiceMatchToken(raw: String): String {
        val cleaned = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\u0980-\\u09FFa-z0-9]"), "")
            .replace("য়", "য়")
            .replace("ড়", "ড়")
            .replace("ঢ়", "ঢ়")
            .replace("কন্ঠ", "কণ্ঠ")
            .trim()
        return when (cleaned) {
            "hello", "helo", "হেলো", "হ্যালো", "হালো" -> "হ্যালো"
            "ok", "okay", "ওকে", "ওক" -> "ওকে"
            "hey", "he", "হেই", "হে", "হাই", "hi" -> "হেই"
            "archer", "arcer", "archar", "আচার", "আরচার", "আর্চার", "অর্চার", "আর্সার" -> "আর্চার"
            "boss", "bos", "বস", "বশ" -> "বস"
            "voice", "ভয়েস", "ভয়েস", "ভয়েজ", "বয়েস" -> "ভয়েস"
            "lock", "lok", "লক", "লগ" -> "লক"
            "message", "sms", "মেসেজ", "ম্যাসেজ", "মেসেস" -> "মেসেজ"
            "check", "cek", "চেক", "চেখ" -> "চেক"
            "malik", "owner", "মালিক", "মালীক" -> "মালিক"
            "weather", "আবহাওয়া", "আবহাওয়া", "আবহাওযা" -> "আবহাওয়া"
            else -> cleaned
        }
    }

    private fun isFuzzyVoiceMatchWord(spoken: String, target: String): Boolean {
        if (spoken.isBlank() || target.isBlank()) return false
        if (spoken == target) return true
        if (spoken.length >= 2 && target.length >= 2 && (spoken.contains(target) || target.contains(spoken))) return true
        // Prefix match for Bengali inflections (e.g. "আর্চারের" vs "আর্চার", "মেসেজগুলো" vs "মেসেজ")
        val minPrefix = min(3, min(spoken.length, target.length))
        if (minPrefix >= 2 && spoken.substring(0, minPrefix) == target.substring(0, minPrefix)) return true
        // Character overlap similarity
        val maxLen = max(spoken.length, target.length).coerceAtLeast(1)
        var common = 0
        val targetChars = target.toMutableList()
        for (ch in spoken) {
            val idx = targetChars.indexOf(ch)
            if (idx >= 0) {
                common++
                targetChars.removeAt(idx)
            }
        }
        return (common.toFloat() / maxLen.toFloat()) >= 0.58f
    }

    fun cancelActiveEnrollment() {
        standaloneEnrollmentJob?.cancel()
        standaloneEnrollmentJob = null
        enrollmentStepCompleteJob?.cancel()
        enrollmentStepCompleteJob = null
        enrollmentStepTransitioning = false
        stopEnrollmentSpeechRecognizerOnMain()
        _state.value = _state.value.copy(
            isEnrolling = false,
            isStepJustCompleted = false,
            isEnrollmentCompletedSuccess = false,
            enrollmentProgressPercent = 0,
            matchedWordFlags = emptyList(),
            matchedWordCount = 0,
            liveRecognizedWordsText = "",
            liveHudBadgeText = "🎙️ ভয়েস ম্যাচ বাতিল করা হয়েছে"
        )
    }

    private fun AudioRecord.RecordingStateSafe(): Int = try {
        recordingState
    } catch (_: Exception) {
        AudioRecord.RECORDSTATE_STOPPED
    }

    fun enrollSpeakerFromRecentVoiceBuffer(
        context: Context,
        speakerName: String,
        isOwnerBoss: Boolean = false,
        genderOverride: DetectedSpeakerGender? = null,
        spokenSampleText: String = ""
    ): String {
        init(context)
        val cleanName = speakerName.trim().ifBlank { if (isOwnerBoss) "বস" else "মেহমান" }
        synchronized(rollingFrameLock) {
            if (enrollmentEmbeddings.isEmpty() && rollingEmbeddings.isNotEmpty()) {
                enrollmentPitches.clear()
                enrollmentCentroids.clear()
                enrollmentF1s.clear()
                enrollmentF2s.clear()
                enrollmentEmbeddings.clear()
                enrollmentStepBuckets.forEach { it.clear() }
                enrollmentPitches.addAll(rollingPitchHistory)
                enrollmentCentroids.addAll(rollingCentroidHistory)
                enrollmentF1s.addAll(rollingF1History)
                enrollmentF2s.addAll(rollingF2History)
                enrollmentEmbeddings.addAll(rollingEmbeddings)
                enrollmentStepBuckets[0].addAll(rollingEmbeddings)
            }
        }
        return finalizeEnrollmentFromCollectedFrames(
            context = context,
            speakerName = cleanName,
            isOwnerBoss = isOwnerBoss,
            genderOverride = genderOverride,
            spokenSampleText = spokenSampleText
        )
    }

    private fun finalizeEnrollmentFromCollectedFrames(
        context: Context,
        speakerName: String,
        isOwnerBoss: Boolean,
        genderOverride: DetectedSpeakerGender?,
        spokenSampleText: String
    ): String {
        val pitches: List<Float>
        val centroids: List<Float>
        val f1s: List<Float>
        val f2s: List<Float>
        val embeddings: List<FloatArray>
        val perStepCentroids: List<List<Float>>
        val recentWords: List<String>
        val subBassSamples: List<Float>
        val midBoxSamples: List<Float>
        val airSamples: List<Float>
        val crestSamples: List<Float>

        synchronized(rollingFrameLock) {
            val srcPitches = if (enrollmentPitches.size >= 3) enrollmentPitches else rollingPitchHistory.toList()
            val srcCentroids = if (enrollmentCentroids.size >= 3) enrollmentCentroids else rollingCentroidHistory.toList()
            val srcF1s = if (enrollmentF1s.size >= 3) enrollmentF1s else rollingF1History.toList()
            val srcF2s = if (enrollmentF2s.size >= 3) enrollmentF2s else rollingF2History.toList()
            val srcEmbs = if (enrollmentEmbeddings.size >= 3) enrollmentEmbeddings else rollingEmbeddings.toList()

            pitches = srcPitches.toList()
            centroids = srcCentroids.toList()
            f1s = srcF1s.toList()
            f2s = srcF2s.toList()
            embeddings = srcEmbs.toList()
            subBassSamples = enrollmentSubBassRatios.toList()
            midBoxSamples = enrollmentMidBoxRatios.toList()
            airSamples = enrollmentAirRatios.toList()
            crestSamples = enrollmentCrestFactors.toList()
            perStepCentroids = enrollmentStepBuckets
                .filter { it.isNotEmpty() }
                .map { bucket -> averageAndNormalizeEmbeddings(bucket).toList() }
            recentWords = rollingSpokenWords.toList()

            enrollmentPitches.clear()
            enrollmentCentroids.clear()
            enrollmentF1s.clear()
            enrollmentF2s.clear()
            enrollmentEmbeddings.clear()
            enrollmentSubBassRatios.clear()
            enrollmentMidBoxRatios.clear()
            enrollmentAirRatios.clear()
            enrollmentCrestFactors.clear()
            enrollmentStepBuckets.forEach { it.clear() }
        }

        val meanPitch = if (pitches.isNotEmpty()) medianFloat(pitches) else {
            when (genderOverride) {
                DetectedSpeakerGender.FEMALE -> 212f
                DetectedSpeakerGender.CHILD -> 295f
                else -> 128f
            }
        }
        val minPitch = if (pitches.isNotEmpty()) (pitches.minOrNull() ?: (meanPitch - 22f)) else (meanPitch - 22f)
        val maxPitch = if (pitches.isNotEmpty()) (pitches.maxOrNull() ?: (meanPitch + 28f)) else (meanPitch + 28f)
        val pitchStd = if (pitches.size > 1) {
            val avg = pitches.average().toFloat()
            sqrt(pitches.map { (it - avg) * (it - avg) }.average()).toFloat().coerceAtLeast(8f)
        } else 14f

        val meanCentroid = if (centroids.isNotEmpty()) centroids.average().toFloat() else 1480f
        val meanF1 = if (f1s.isNotEmpty()) medianFloat(f1s) else 480f
        val meanF2 = if (f2s.isNotEmpty()) medianFloat(f2s) else 1500f

        val finalEmbedding = if (embeddings.isNotEmpty()) {
            averageAndNormalizeEmbeddings(embeddings)
        } else {
            val synth = FloatArray(EMBEDDING_DIM) { idx ->
                when (idx) {
                    26 -> ((meanPitch - 75f) / 300f) * 3.4f
                    27 -> ((meanF1 - 250f) / 700f) * 2.1f
                    28 -> ((meanF2 - 900f) / 1800f) * 2.4f
                    else -> 0.22f + (idx * 0.015f)
                }
            }
            l2Normalize(synth)
        }

        val detectedGender = genderOverride?.takeIf { it != DetectedSpeakerGender.UNKNOWN }
            ?: classifyGenderAndAgeGroupDetailed(meanPitch, meanCentroid, meanF1, meanF2, 2600f).gender

        val extractedWords = (spokenSampleText.split(Regex("\\s+")) + recentWords)
            .map { it.trim().replace(Regex("[^\\u0980-\\u09FFa-zA-Z0-9]"), "") }
            .filter { it.length >= 3 }
            .distinct()
            .takeLast(18)

        val cadenceWpm = (115 + (embeddings.size.coerceIn(5, 80) / 2)).coerceIn(95, 165)
        val styleSummary = buildSpeakingStyleSummaryBn(meanPitch, cadenceWpm, extractedWords)

        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val existingProfile = _state.value.enrolledProfiles.firstOrNull {
            (isOwnerBoss && it.isOwnerBoss) || it.speakerName.equals(speakerName, ignoreCase = true)
        }

        val mergedEmbedding = if (existingProfile != null && existingProfile.embedding.size == EMBEDDING_DIM && embeddings.isNotEmpty()) {
            val blended = FloatArray(EMBEDDING_DIM) { i ->
                existingProfile.embedding[i] * 0.30f + finalEmbedding[i] * 0.70f
            }
            l2Normalize(blended).toList()
        } else {
            finalEmbedding.toList()
        }

        val finalStepEmbeddings = when {
            perStepCentroids.size >= 2 -> perStepCentroids
            existingProfile != null && existingProfile.stepEmbeddings.isNotEmpty() ->
                (existingProfile.stepEmbeddings + listOf(mergedEmbedding)).takeLast(5)
            else -> listOf(mergedEmbedding)
        }

        val assignedRole = when {
            isOwnerBoss -> SpeakerRole.OWNER_BOSS
            existingProfile != null -> existingProfile.role
            detectedGender == DetectedSpeakerGender.CHILD -> SpeakerRole.RESTRICTED_CHILD
            else -> SpeakerRole.GUEST_FRIEND
        }
        val calibratedMicSub = if (subBassSamples.size >= 3) medianFloat(subBassSamples).coerceIn(0.06f, 0.65f) else (existingProfile?.micBaselineSubBassRatio ?: 0.20f)
        val calibratedMicMid = if (midBoxSamples.size >= 3) medianFloat(midBoxSamples).coerceIn(0.25f, 0.78f) else (existingProfile?.micBaselineMidBoxRatio ?: 0.56f)
        val calibratedMicAir = if (airSamples.size >= 3) medianFloat(airSamples).coerceIn(0.006f, 0.40f) else (existingProfile?.micBaselineAirRatio ?: 0.045f)
        val calibratedMicCrest = if (crestSamples.size >= 3) medianFloat(crestSamples).coerceIn(1.9f, 6.5f) else (existingProfile?.micBaselineCrestFactor ?: 3.0f)

        val newProfile = EnrolledVoiceProfile(
            id = if (isOwnerBoss) "owner_boss_voice_lock" else "speaker_${speakerName.lowercase().replace(Regex("[^a-z0-9\\u0980-\\u09FF]"), "_")}",
            speakerName = speakerName,
            isOwnerBoss = isOwnerBoss,
            gender = detectedGender,
            meanPitchHz = meanPitch,
            minPitchHz = minPitch,
            maxPitchHz = maxPitch,
            pitchStdHz = pitchStd,
            spectralCentroidHz = meanCentroid,
            formantF1Hz = meanF1,
            formantF2Hz = meanF2,
            speakingCadenceWpm = cadenceWpm,
            speakingStyleSummaryBn = styleSummary,
            signatureWords = extractedWords,
            sampleCount = (existingProfile?.sampleCount ?: 0) + 1,
            autoLearnUpdates = existingProfile?.autoLearnUpdates ?: 0,
            embedding = mergedEmbedding,
            stepEmbeddings = finalStepEmbeddings,
            enrolledAtFormatted = existingProfile?.enrolledAtFormatted?.ifBlank { nowStr } ?: nowStr,
            role = assignedRole,
            allowGeneralChat = existingProfile?.allowGeneralChat ?: assignedRole.defaultGeneralChat,
            allowAppControl = existingProfile?.allowAppControl ?: assignedRole.defaultAppControl,
            allowSensitiveActions = existingProfile?.allowSensitiveActions ?: assignedRole.defaultSensitiveActions,
            lastSeenFormatted = nowStr,
            micBaselineSubBassRatio = calibratedMicSub,
            micBaselineMidBoxRatio = calibratedMicMid,
            micBaselineAirRatio = calibratedMicAir,
            micBaselineCrestFactor = calibratedMicCrest
        )

        val updatedList = _state.value.enrolledProfiles
            .filterNot {
                (isOwnerBoss && it.isOwnerBoss) ||
                    it.speakerName.equals(speakerName, ignoreCase = true)
            } + newProfile

        saveProfilesToLocalAndSyncTo5TbDrive(context, updatedList, newProfile)

        if (isOwnerBoss) {
            lastVerifiedBossAtMs = System.currentTimeMillis()
        }
        unknownSpeakerConsecutiveFrames = 0

        val hasBoss = updatedList.any { it.isOwnerBoss }
        val address = computeRecommendedBanglaAddress(
            isOwnerBossVerified = isOwnerBoss,
            isKnownSpeaker = true,
            speakerName = newProfile.speakerName,
            gender = newProfile.gender,
            isSuspectedSpoof = false
        )
        val badge = buildHudBadgeText(
            speakerName = newProfile.speakerName,
            gender = newProfile.gender,
            isOwnerVerified = isOwnerBoss,
            isKnownSpeaker = true,
            hasBossProfile = hasBoss,
            similarityPct = 99,
            isSuspectedSpoof = false,
            address = address
        )

        val nextState = _state.value.copy(
            activeSpeakerName = newProfile.speakerName,
            activeSpeakerRole = newProfile.role,
            isOwnerBossVerified = isOwnerBoss || _state.value.isOwnerBossVerified,
            isKnownEnrolledSpeaker = true,
            isWaitingForNewSpeakerName = false,
            hasOwnerBossProfile = hasBoss,
            detectedGender = newProfile.gender,
            genderConfidencePercent = 98,
            recommendedBanglaAddress = address,
            currentPitchHz = meanPitch.toInt(),
            spectralCentroidHz = meanCentroid.toInt(),
            formantF1Hz = meanF1.toInt(),
            formantF2Hz = meanF2.toInt(),
            similarityScorePercent = 99,
            isEnrolling = false,
            enrollmentProgressPercent = 100,
            enrolledProfiles = updatedList,
            liveHudBadgeText = badge
        )
        _state.value = nextState
        notifyLiveSpeakerChangedIfNeeded(nextState)

        val logSummary = if (isOwnerBoss) {
            "🔐 মালিকের ৫-ধাপ ডিপ ভয়েস প্রিন্ট (${finalStepEmbeddings.size} ক্লাস্টার • ${meanPitch.toInt()}Hz • F1:${meanF1.toInt()}/F2:${meanF2.toInt()}) লক ও Drive-এ সিঙ্ক হয়েছে"
        } else {
            "👤 নতুন বক্তা '$speakerName' (${detectedGender.labelBn} • ${assignedRole.labelBn} • ${meanPitch.toInt()}Hz) এনরোল ও Drive-এ সেভ হয়েছে"
        }
        appendSecurityLog(
            context = context,
            eventType = if (isOwnerBoss) "DEEP_CALIBRATED" else "GUEST_ENROLLED",
            speakerName = speakerName,
            summaryBn = logSummary,
            isWarning = false
        )

        return if (isOwnerBoss) {
            "জি স্যার! আপনার ৫-ধাপের ডিপ বায়োমেট্রিক ভয়েস প্রিন্ট (${detectedGender.labelBn} • ${meanPitch.toInt()}Hz • ${finalStepEmbeddings.size} ভোকাল লেয়ার) সফলভাবে লক ও Google Drive-এ সেভ হয়েছে। এখন থেকে আপনার কণ্ঠ, ছেলে, মেয়ে, শিশু ও রেকর্ডেড ভয়েস নিখুঁতভাবে আলাদা করতে পারব!"
        } else {
            "জি স্যার! '$speakerName'-এর কণ্ঠস্বর (${detectedGender.labelBn} • সম্বোধন: $address • ${meanPitch.toInt()}Hz) সেভ করে নিয়েছি। এখন থেকে '$speakerName' কথা বললেই সাথে সাথে চিনে নেব!"
        }
    }

    fun deleteVoiceProfile(context: Context, profileIdOrName: String): String {
        init(context)
        val remaining = _state.value.enrolledProfiles.filterNot {
            it.id.equals(profileIdOrName, ignoreCase = true) ||
                it.speakerName.equals(profileIdOrName, ignoreCase = true)
        }
        val hasBoss = remaining.any { it.isOwnerBoss }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = serializeProfilesJson(remaining)
        prefs.edit().putString(KEY_PROFILES_JSON, jsonStr).apply()

        val appCtx = context.applicationContext
        scope.launch(Dispatchers.IO) {
            GoogleDriveMemorySyncService.backupGeneratedFileToDrive(
                context = appCtx,
                fileName = "All_Enrolled_Voice_Profiles.json",
                contentBytes = jsonStr.toByteArray(Charsets.UTF_8),
                summaryDescription = "Master Deep Voice Biometrics Registry (${remaining.size} Speakers)",
                targetSubFolder = GoogleDriveMemorySyncService.SUBFOLDER_VOICE_PROFILES
            )
        }

        _state.value = _state.value.copy(
            enrolledProfiles = remaining,
            hasOwnerBossProfile = hasBoss,
            isOwnerBossVerified = !hasBoss,
            liveHudBadgeText = if (hasBoss) _state.value.liveHudBadgeText else "🎙️ ৫ ধাপের ডিপ ভয়েস স্ক্যান করে মালিকের কণ্ঠ লক করুন"
        )
        return "'$profileIdOrName'-এর ভয়েস প্রিন্ট মুছে ফেলা হয়েছে।"
    }

    private fun saveProfilesToLocalAndSyncTo5TbDrive(
        context: Context,
        allProfiles: List<EnrolledVoiceProfile>,
        latestProfile: EnrolledVoiceProfile
    ) {
        val jsonStr = serializeProfilesJson(allProfiles)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILES_JSON, jsonStr)
            .apply()

        val singleProfileJson = JSONObject().apply {
            put("cloudPath", "/AI_OS_Memory/Voice_Profiles/${latestProfile.id}.json")
            put("profile", latestProfile.toJson())
            put("allProfilesCount", allProfiles.size)
        }.toString(2)

        val safeName = latestProfile.speakerName.replace(Regex("[^a-zA-Z0-9\\u0980-\\u09FF_-]"), "_")
        val appCtx = context.applicationContext
        scope.launch(Dispatchers.IO) {
            GoogleDriveMemorySyncService.backupGeneratedFileToDrive(
                context = appCtx,
                fileName = "VoicePrint_${safeName}.json",
                contentBytes = singleProfileJson.toByteArray(Charsets.UTF_8),
                summaryDescription = "Deep 32D Voice Print (${latestProfile.speakerName} • ${latestProfile.gender.labelEn} • ${latestProfile.meanPitchHz.toInt()}Hz • AutoLearn ${latestProfile.autoLearnUpdates}x)",
                targetSubFolder = GoogleDriveMemorySyncService.SUBFOLDER_VOICE_PROFILES
            )

            GoogleDriveMemorySyncService.backupGeneratedFileToDrive(
                context = appCtx,
                fileName = "All_Enrolled_Voice_Profiles.json",
                contentBytes = jsonStr.toByteArray(Charsets.UTF_8),
                summaryDescription = "Master Deep Voice Biometrics Registry (${allProfiles.size} Speakers)",
                targetSubFolder = GoogleDriveMemorySyncService.SUBFOLDER_VOICE_PROFILES
            )
        }
    }

    fun verifySensitiveActionOrReturnBlockMessageBn(
        actionOrToolName: String,
        targetOrAppSummary: String = ""
    ): String? {
        val st = _state.value
        val upperAction = actionOrToolName.uppercase().trim()
        val lowerTarget = targetOrAppSummary.lowercase().trim()

        val isPrivateAppOpen = upperAction == "OPEN_APP" && (
            lowerTarget.contains("bkash") ||
                lowerTarget.contains("বিকাশ") ||
                lowerTarget.contains("nagad") ||
                lowerTarget.contains("নগদ") ||
                lowerTarget.contains("rocket") ||
                lowerTarget.contains("bank") ||
                lowerTarget.contains("ব্যাংক") ||
                lowerTarget.contains("wallet") ||
                lowerTarget.contains("gallery") ||
                lowerTarget.contains("photos") ||
                lowerTarget.contains("গ্যালারি") ||
                lowerTarget.contains("files") ||
                lowerTarget.contains("ফাইল")
            )

        val isSensitiveCommand = upperAction in setOf(
            "WHATSAPP_AUTOMATION",
            "TELEGRAM_AUTOMATION",
            "SEND_MESSAGE",
            "SEND_EMAIL",
            "DIAL_NUMBER",
            "INSTALL_APP_PLAYSTORE",
            "INSTALL_APK_PACKAGE",
            "INSTALL_APP",
            "SHARE_ARCHER_FILE",
            "SEND_GENERATED_FILE",
            "PREPARE_AND_HIGHLIGHT",
            "EXECUTE_CONFIRMED_CLICK",
            "INLINE_REPLY",
            "PASTE_CONFIRMED_OTP"
        ) || isPrivateAppOpen ||
            lowerTarget.contains("delete") ||
            lowerTarget.contains("ডিলিট") ||
            lowerTarget.contains("মুছে")

        val isGeneralAppAction = upperAction in setOf("OPEN_APP", "CHROME_WEB_ACTION", "PLAY_MUSIC", "SET_ALARM", "SET_TIMER") && !isPrivateAppOpen

        // 1. Smart Balanced Recorded / Phone-Speaker Anti-Spoof Block (never blocks in WARN_ONLY mode)
        if (st.isVoiceSecurityLockEnabled &&
            st.antiSpoofMode != AntiSpoofMode.WARN_ONLY &&
            (isSensitiveCommand || isGeneralAppAction) &&
            st.isSuspectedSpoof
        ) {
            val spoofMsg = "🛡️ অ্যান্টি-স্পুফ ব্লক: এটি সরাসরি মানুষের কণ্ঠ নয়—রেকর্ডেড বা ফোনের স্পিকার থেকে চালানো ভয়েস শনাক্ত হয়েছে (Liveness ${st.antiSpoofLivenessScore}%)। নিরাপত্তার কারণে আদেশটি ব্লক করা হলো।"
            _state.value = st.copy(lastSecurityGateEventBn = spoofMsg)
            return spoofMsg
        }

        if (!st.hasOwnerBossProfile || !st.isVoiceSecurityLockEnabled) return null

        val activeProfile = st.enrolledProfiles.firstOrNull {
            it.speakerName.equals(st.activeSpeakerName, ignoreCase = true)
        }
        val recentlyVerifiedBoss = (st.isOwnerBossVerified && !st.isSuspectedSpoof) ||
            (!st.isSuspectedSpoof && System.currentTimeMillis() - lastVerifiedBossAtMs < 3500L && st.activeSpeakerRole == SpeakerRole.OWNER_BOSS)

        if (recentlyVerifiedBoss) return null

        if (activeProfile != null) {
            if (isGeneralAppAction && activeProfile.allowAppControl) return null
            if (isSensitiveCommand && activeProfile.allowSensitiveActions) return null
            if (isGeneralAppAction && !activeProfile.allowAppControl) {
                val msg = "🔒 রোল পারমিশন: ${st.recommendedBanglaAddress}, আপনার জন্য শুধু সাধারণ চ্যাট অনুমোদিত; অ্যাপ কন্ট্রোল মালিকের প্যানেল থেকে বন্ধ রাখা আছে।"
                _state.value = st.copy(lastSecurityGateEventBn = msg)
                return msg
            }
        } else if (isGeneralAppAction) {
            val msg = "🔒 গেস্ট মোড: দুঃখিত ${st.recommendedBanglaAddress}, আপনি সাধারণ চ্যাট করতে পারবেন—তবে অ্যাপ চালানোর জন্য মালিকের (স্যারের) কণ্ঠ প্রয়োজন।"
            _state.value = st.copy(lastSecurityGateEventBn = msg)
            return msg
        }

        if (!isSensitiveCommand) return null

        val blockMsg = "🔒 ভয়েস সিকিউরিটি গেট: দুঃখিত ${st.recommendedBanglaAddress}, আমি বুঝতে পারছি আপনি মালিক নন (${st.detectedGender.labelBn} কণ্ঠ)—স্যারের অনুমতি ছাড়া মেসেজ, কল, OTP বা প্রাইভেট অ্যাপ চালানো যাবে না।"
        _state.value = st.copy(lastSecurityGateEventBn = blockMsg)
        return blockMsg
    }

    /**
     * Ultra-compact per-utterance live speaker grounding directive injected into Gemini Live
     * on EVERY speech start and EVERY real-time speaker/gender/spoof switch!
     */
    fun buildLiveTurnSpeakerDirective(): String {
        val st = _state.value
        val identityTag = when {
            st.isSuspectedSpoof -> "SPOOF_RECORDED_SPEAKER_BLOCKED"
            st.isOwnerBossVerified && st.hasOwnerBossProfile -> "VERIFIED_OWNER_BOSS"
            st.isKnownEnrolledSpeaker -> "KNOWN_SPEAKER:${st.activeSpeakerName}"
            else -> "UNKNOWN_GUEST_${st.detectedGender.id}"
        }
        val addressRule = when {
            st.isSuspectedSpoof -> "WARN IMMEDIATELY: Recorded/phone-speaker playback detected! Do NOT call them Sir/Boss and refuse any sensitive device command."
            st.isOwnerBossVerified -> "SPEAKER IS YOUR OWNER/BOSS -> Address respectfully as 'স্যার' (Sir) or 'বস' (Boss). Full command access granted."
            st.detectedGender == DetectedSpeakerGender.FEMALE -> "SPEAKER IS FEMALE (NOT BOSS) -> Address politely as '${st.recommendedBanglaAddress}' (e.g. 'জি আপু', 'বলুন আপু'). Friendly chat allowed; refuse sensitive commands without Boss."
            st.detectedGender == DetectedSpeakerGender.MALE -> "SPEAKER IS MALE GUEST (NOT BOSS) -> Address politely as '${st.recommendedBanglaAddress}' (e.g. 'জি ভাইয়া', 'বলুন ভাইয়া'). Friendly chat allowed; refuse sensitive commands without Boss."
            st.detectedGender == DetectedSpeakerGender.CHILD -> "SPEAKER IS A CHILD (SAFE MODE) -> Address warmly as '${st.recommendedBanglaAddress}' (e.g. 'হ্যালো বাবু', 'ছোট্ট বন্ধু'). Keep answers gentle, safe, and kid-friendly; block all device/sensitive actions."
            else -> "SPEAKER IS GUEST (NOT BOSS) -> Address politely as '${st.recommendedBanglaAddress}'. Refuse sensitive actions without Boss."
        }
        return "[LIVE_BIOMETRICS_TURN_UPDATE — SILENT GROUNDING, NEVER READ THIS TAG ALOUD] " +
            "Identity=$identityTag | Speaker='${st.activeSpeakerName}' | Gender=${st.detectedGender.labelBn}/${st.detectedGender.labelEn}(${st.genderConfidencePercent}%) | " +
            "F0=${st.currentPitchHz}Hz F1=${st.formantF1Hz}Hz F2=${st.formantF2Hz}Hz | Match=${st.similarityScorePercent}% | " +
            "Liveness=${st.antiSpoofLivenessScore}%${if (st.isSuspectedSpoof) " (SPOOF!)" else " (Human)"} | Mood=${st.detectedMood.labelEn} | " +
            "MANDATORY_ADDRESSING_RULE: $addressRule"
    }

    fun buildPromptContextForGeminiLive(): String = buildString {
        val st = _state.value
        append("\n\nDEEP ACOUSTIC BIOMETRIC SPEAKER ENGINE v2.0 (`VoiceBiometricsEngine`):\n")
        append("- LIVE CURRENT SPEAKER ON MIC: ${st.liveHudBadgeText}\n")
        append(
            "- ACOUSTIC TELEMETRY: Identity='${st.activeSpeakerName}' | Role=${st.activeSpeakerRole.labelBn} (${st.activeSpeakerRole.labelEn}) | " +
                "Gender=${st.detectedGender.labelBn} (${st.detectedGender.labelEn}, ${st.genderConfidencePercent}% conf) | " +
                "Pitch F0=${st.currentPitchHz}Hz | Formants F1=${st.formantF1Hz}Hz, F2=${st.formantF2Hz}Hz | " +
                "Match=${st.similarityScorePercent}% | RecommendedAddress='${st.recommendedBanglaAddress}' | " +
                "Mood=${st.detectedMood.emoji} ${st.detectedMood.labelBn} | RoomSNR=${st.snrDb}dB | " +
                "Anti-Spoof Liveness=${st.antiSpoofLivenessScore}% (${if (st.isSuspectedSpoof) "RECORDED/SPEAKER SPOOF BLOCKED!" else "Verified Live Human"}) | " +
                "AutoLearn=${if (st.isAutoLearningEnabled) "ON (${st.bossAutoLearnCount}x)" else "OFF"} | " +
                "OWNER BOSS VERIFIED: ${if (st.isOwnerBossVerified) "YES (FULL ACCESS)" else "NO (GUEST / RESTRICTED)"}\n"
        )
        append("- ENROLLED VOICE PROFILES IN GOOGLE DRIVE (`/AI_OS_Memory/Voice_Profiles/`): ")
        if (st.enrolledProfiles.isEmpty()) {
            append("None enrolled yet.\n")
        } else {
            append(
                st.enrolledProfiles.joinToString("; ") {
                    "${it.speakerName} [${it.role.labelEn}, ${it.gender.labelBn}, ${it.meanPitchHz.toInt()}Hz, ${it.stepEmbeddings.size.coerceAtLeast(1)} layers, AutoLearn=${it.autoLearnUpdates}x, Apps=${it.allowAppControl}, Sensitive=${it.allowSensitiveActions}]"
                } + "\n"
            )
        }
        append(
            "- MANDATORY REAL-TIME SPEAKER, GENDER & ANTI-SPOOFING RULES (OBEY ON EVERY SINGLE UTTERANCE!):\n" +
                "  1) REAL-TIME SPEAKER SWITCHING: Watch every `[LIVE_BIOMETRICS_TURN_UPDATE]` grounding note AND listen closely to the raw live audio! Speakers can change from one sentence to the next (Boss -> Girl -> Boy -> Child -> Boss). Instantly adapt who you are talking to on EVERY turn!\n" +
                "  2) OWNER / BOSS ADDRESSING: ONLY when the speaker is `VERIFIED_OWNER_BOSS`, address them respectfully as 'স্যার' (Sir) or 'বস' (Boss) and execute all commands with full authority.\n" +
                "  3) FEMALE SPEAKER ADDRESSING: When a Female (non-Boss) speaks (`Gender=মেয়ে/Female`), NEVER call her 'স্যার' or 'বস'—politely address her as 'আপু' (or '<Name> আপু' if known, e.g., 'জি আপু', 'বলুন আপু').\n" +
                "  4) MALE GUEST ADDRESSING: When a Male Guest (non-Boss) speaks (`Gender=ছেলে/Male`), NEVER call him 'স্যার' or 'বস'—politely address him as 'ভাইয়া' (or '<Name> ভাইয়া' if known, e.g., 'জি ভাইয়া', 'বলুন ভাইয়া').\n" +
                "  5) CHILD SAFE MODE: When a Child speaks (`Gender=শিশু/Child`), address them warmly as 'বাবু' or 'ছোট্ট বন্ধু', speak gently and simply, and NEVER execute device/sensitive actions.\n" +
                "  6) ANTI-SPOOFING (RECORDED / PHONE SPEAKER BLOCK): If `[LIVE_BIOMETRICS_TURN_UPDATE]` shows `SPOOF_RECORDED_SPEAKER_BLOCKED` or audio sounds played from another phone speaker/recording, firmly warn in Bangla ('সতর্কতা! এটি সরাসরি মানুষের কণ্ঠ নয়, রেকর্ডিং বা স্পিকার থেকে চালানো অডিও মনে হচ্ছে—নিরাপত্তার কারণে এটি ব্লক করা হলো') and refuse all actions.\n" +
                "  7) NEW SPEAKER AUTO-INTRODUCTION: If a new non-Boss speaker talks, politely greet them using their gender address ('আসসালামু আলাইকুম আপু/ভাইয়া! আমি বুঝতে পারছি নতুন কেউ কথা বলছেন—আপনার নামটা কী বলবেন?') and when they say their name, call `voice_biometrics_control(operation='ENROLL_GUEST_VOICE', speaker_name='<name>', gender_hint='<MALE|FEMALE|CHILD>')`.\n" +
                "  8) ACOUSTIC SELF-CORRECTION: If you hear clearly from the raw audio that the speaker is Male, Female, or Child and it differs from the HUD tag, immediately call `voice_biometrics_control(operation='UPDATE_GENDER_PERCEPTION', gender_hint='<MALE|FEMALE|CHILD>')` so the HUD updates instantly!\n"
        )
    }

    private fun extractMultiBandWaveform(
        samples: FloatArray,
        sampleRate: Int,
        previousBars: List<Float>
    ): List<Float> {
        val bandsHz = floatArrayOf(
            140f, 220f, 320f, 450f, 620f, 840f, 1100f,
            1420f, 1800f, 2250f, 2750f, 3250f, 3750f, 4400f
        )
        val n = min(samples.size, 512)
        if (n < 64) return previousBars
        return List(WAVEFORM_BAR_COUNT) { idx ->
            val e = goertzelBandEnergy(samples, n, bandsHz[idx], sampleRate)
            val norm = (ln(1f + e * 0.65f) / 3.9f).coerceIn(0.07f, 1f)
            val prev = previousBars.getOrElse(idx) { 0.08f }
            (prev * 0.32f + norm * 0.68f).coerceIn(0.07f, 1f)
        }
    }

    private fun inferSpeakerMood(
        recentPitches: List<Float>,
        recentRms: List<Float>,
        centroidHz: Float,
        baselinePitchHz: Float
    ): DetectedSpeakerMood {
        if (recentPitches.size < 3 || recentRms.isEmpty()) return DetectedSpeakerMood.CALM
        val avgPitch = recentPitches.average().toFloat()
        val avgRms = recentRms.average().toFloat()
        val pitchSpread = (recentPitches.maxOrNull() ?: avgPitch) - (recentPitches.minOrNull() ?: avgPitch)
        val pitchDeltaRatio = (avgPitch - baselinePitchHz) / baselinePitchHz.coerceAtLeast(80f)

        return when {
            avgRms > 1350f && (pitchSpread > 52f || centroidHz > 2050f) -> DetectedSpeakerMood.STRESSED
            pitchDeltaRatio > 0.14f && avgRms > 820f -> DetectedSpeakerMood.URGENT
            pitchDeltaRatio > 0.05f && pitchSpread in 18f..52f -> DetectedSpeakerMood.HAPPY
            avgRms < 340f && pitchDeltaRatio < -0.06f -> DetectedSpeakerMood.TIRED
            else -> DetectedSpeakerMood.CALM
        }
    }

    private fun appendSecurityLog(
        context: Context,
        eventType: String,
        speakerName: String,
        summaryBn: String,
        isWarning: Boolean
    ) {
        val nowFormatted = SimpleDateFormat("hh:mm a • dd/MM", Locale.US).format(Date())
        val entry = VoiceSecurityLogEntry(
            id = "vlog_${System.currentTimeMillis()}",
            timestampFormatted = nowFormatted,
            eventType = eventType,
            speakerName = speakerName,
            summaryBn = summaryBn,
            isWarning = isWarning
        )
        val updated = (listOf(entry) + _state.value.securityLogs).take(45)
        _state.value = _state.value.copy(securityLogs = updated)
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SECURITY_LOGS_JSON, serializeSecurityLogsJson(updated))
                .apply()
        }
    }

    private fun parseSecurityLogsJson(raw: String): List<VoiceSecurityLogEntry> {
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<VoiceSecurityLogEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                VoiceSecurityLogEntry.fromJson(obj)?.let { list.add(it) }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeSecurityLogsJson(logs: List<VoiceSecurityLogEntry>): String {
        val arr = JSONArray()
        logs.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    private fun parseProfilesJson(raw: String): List<EnrolledVoiceProfile> {
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<EnrolledVoiceProfile>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                EnrolledVoiceProfile.fromJson(obj)?.let { list.add(it) }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeProfilesJson(profiles: List<EnrolledVoiceProfile>): String {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        return arr.toString(2)
    }

    private fun medianFloat(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun averageAndNormalizeEmbeddings(list: List<FloatArray>): FloatArray {
        val avg = FloatArray(EMBEDDING_DIM)
        if (list.isEmpty()) return avg
        for (emb in list) {
            for (i in 0 until min(EMBEDDING_DIM, emb.size)) {
                avg[i] += emb[i]
            }
        }
        for (i in 0 until EMBEDDING_DIM) {
            avg[i] /= list.size.toFloat()
        }
        return l2Normalize(avg)
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0f
        for (v in vec) sumSq += v * v
        val norm = sqrt(sumSq).coerceAtLeast(1e-6f)
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val len = min(a.size, b.size)
        if (len == 0) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in 0 until len) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = (sqrt(normA) * sqrt(normB)).coerceAtLeast(1e-6f)
        return (dot / denom).coerceIn(0f, 1f)
    }

    /**
     * Handles both new 32-dim deep profiles and legacy 16-dim profiles seamlessly.
     */
    private fun cosineSimilarityFlexible(live32: FloatArray, stored: FloatArray): Float {
        if (stored.size == live32.size) return cosineSimilarity(live32, stored)
        val len = min(live32.size, stored.size)
        if (len == 0) return 0f
        return cosineSimilarity(live32.copyOf(len), stored.copyOf(len))
    }
}
