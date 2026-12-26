package com.naman.anaya.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.naman.anaya.logging.AnayaLogger
import com.naman.anaya.logging.LogCategory
import com.naman.anaya.logging.LogLevel
import com.naman.anaya.ui.TtsStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Single locked natural female Hindi TextToSpeech engine for ANAYA.
 * Used identically for Voice Test, normal text replies, and Live API text-only/output-failure fallback.
 * Never randomly switches voices once selected.
 */
class AnayaTtsEngine(
    context: Context,
    private val onSpeakingChanged: (Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val hindiLocale = Locale.forLanguageTag("hi-IN")

    private var tts: TextToSpeech? = null
    private var lockedVoiceName: String? = null
    private val pendingUtterances = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    private val _status = MutableStateFlow(TtsStatus())
    val status: StateFlow<TtsStatus> = _status.asStateFlow()

    private val maleHints = listOf("male", "madhur", "hemant", "prabhat", "ravi", "raj", "arjun", "hie-ind-m")
    private val femaleHints = listOf("female", "swara", "kalpana", "neerja", "priya", "hia", "hid", "hie", "network")

    init {
        initTts()
    }

    private fun initTts() {
        AnayaLogger.log(LogLevel.INFO, LogCategory.TTS, "Initializing Android TextToSpeech (hi-IN)")
        tts = TextToSpeech(appContext) { result ->
            if (result != TextToSpeech.SUCCESS) {
                val msg = "TextToSpeech engine initialization failed (code=$result)"
                AnayaLogger.log(LogLevel.ERROR, LogCategory.TTS, "TTS initialization failed", msg)
                _status.value = TtsStatus(initialized = false, error = msg)
                return@TextToSpeech
            }

            val engine = tts ?: return@TextToSpeech
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            engine.setSpeechRate(0.98f)
            engine.setPitch(1.04f)

            val langResult = engine.setLanguage(hindiLocale)
            val missingData = langResult == TextToSpeech.LANG_MISSING_DATA
            val supported = langResult != TextToSpeech.LANG_NOT_SUPPORTED && !missingData

            if (!supported) {
                AnayaLogger.log(
                    LogLevel.WARN,
                    LogCategory.TTS,
                    if (missingData) "Hindi TTS voice data missing on device" else "Hindi TTS locale not supported",
                    "Install Hindi voice data under Android Settings > Text-to-speech output."
                )
            }

            val selectedVoice = selectAndLockFemaleHindiVoice(engine)
            if (selectedVoice != null) {
                engine.voice = selectedVoice
                lockedVoiceName = selectedVoice.name
                AnayaLogger.log(
                    LogLevel.OK,
                    LogCategory.TTS,
                    "Locked female Hindi TTS voice",
                    "${selectedVoice.name} (${selectedVoice.locale})"
                )
            }

            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    AnayaLogger.log(LogLevel.OK, LogCategory.TTS, "TTS playback started", utteranceId)
                    onSpeakingChanged(true)
                }

                override fun onDone(utteranceId: String?) {
                    AnayaLogger.log(LogLevel.OK, LogCategory.TTS, "TTS playback completed", utteranceId)
                    if (utteranceId != null) {
                        pendingUtterances.remove(utteranceId)?.complete(true)
                    }
                    if (pendingUtterances.isEmpty()) {
                        onSpeakingChanged(false)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    AnayaLogger.log(LogLevel.ERROR, LogCategory.TTS, "TTS playback error", utteranceId)
                    if (utteranceId != null) {
                        pendingUtterances.remove(utteranceId)?.complete(false)
                    }
                    if (pendingUtterances.isEmpty()) {
                        onSpeakingChanged(false)
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    AnayaLogger.log(
                        LogLevel.ERROR,
                        LogCategory.TTS,
                        "TTS playback error",
                        "id=$utteranceId, code=$errorCode"
                    )
                    if (utteranceId != null) {
                        pendingUtterances.remove(utteranceId)?.complete(false)
                    }
                    if (pendingUtterances.isEmpty()) {
                        onSpeakingChanged(false)
                    }
                }
            })

            _status.value = TtsStatus(
                initialized = true,
                hindiAvailable = supported || selectedVoice != null,
                missingVoiceData = missingData,
                lockedVoiceName = selectedVoice?.name,
                lockedVoiceLocale = selectedVoice?.locale?.toLanguageTag() ?: hindiLocale.toLanguageTag()
            )
            AnayaLogger.log(LogLevel.OK, LogCategory.TTS, "TextToSpeech initialized", "hindiAvailable=${_status.value.hindiAvailable}")
        }
    }

    private fun selectAndLockFemaleHindiVoice(engine: TextToSpeech): Voice? {
        val available = engine.voices ?: return null
        val hindiVoices = available.filter { v ->
            val lang = v.locale.language.lowercase(Locale.US)
            lang == "hi"
        }
        if (hindiVoices.isEmpty()) return null

        // Keep locked voice unchanged once picked
        lockedVoiceName?.let { locked ->
            hindiVoices.firstOrNull { it.name == locked }?.let { return it }
        }

        return hindiVoices.maxByOrNull { v ->
            val lower = v.name.lowercase(Locale.US)
            var score = 0
            if (v.locale.country.equals("IN", ignoreCase = true)) score += 40
            if (femaleHints.any { lower.contains(it) }) score += 50
            if (maleHints.any { lower.contains(it) }) score -= 60
            if (v.quality >= Voice.QUALITY_HIGH) score += 20
            if (!v.isNetworkConnectionRequired) score += 10
            score
        }
    }

    /**
     * Speaks text sequentially using QUEUE_ADD so consecutive replies never overlap.
     */
    suspend fun speak(text: String, isTest: Boolean = false): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val engine = tts
        if (engine == null || !_status.value.initialized) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.TTS, "TTS speak requested before engine ready")
            return false
        }

        val utteranceId = if (isTest) "anaya-test-${UUID.randomUUID()}" else "anaya-${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        pendingUtterances[utteranceId] = deferred

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }

        AnayaLogger.log(
            LogLevel.INFO,
            LogCategory.TTS,
            if (isTest) "Voice test TTS requested" else "TTS speak requested",
            "voice=${lockedVoiceName ?: "hi-IN default"}, chars=${clean.length}"
        )

        val status = engine.speak(clean, TextToSpeech.QUEUE_ADD, params, utteranceId)
        if (status != TextToSpeech.SUCCESS) {
            pendingUtterances.remove(utteranceId)
            AnayaLogger.log(LogLevel.ERROR, LogCategory.TTS, "TTS engine.speak() rejected request", "status=$status")
            return false
        }

        val timeoutMs = (clean.length * 140L).coerceIn(10_000L, 45_000L)
        return withTimeoutOrNull(timeoutMs) {
            deferred.await()
        } ?: run {
            pendingUtterances.remove(utteranceId)
            AnayaLogger.log(LogLevel.WARN, LogCategory.TTS, "TTS completion timed out", utteranceId)
            false
        }
    }

    fun stop(reason: String) {
        try {
            tts?.stop()
        } catch (_: Exception) {}
        pendingUtterances.values.forEach { it.complete(false) }
        pendingUtterances.clear()
        onSpeakingChanged(false)
        AnayaLogger.log(LogLevel.INFO, LogCategory.TTS, "TTS stopped", reason)
    }

    fun shutdown() {
        stop("shutdown")
        try {
            tts?.shutdown()
        } catch (_: Exception) {}
        tts = null
    }
}
