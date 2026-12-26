package com.naman.anaya.ui

enum class AssistantState {
    DISCONNECTED,
    CONNECTING,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR
}

enum class MicPermissionState { UNKNOWN, GRANTED, DENIED }

enum class VoiceSource { LIVE_PCM, GEMINI_TTS, DEVICE_TTS, NONE }

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val spokenVia: VoiceSource = VoiceSource.NONE,
    val isTest: Boolean = false
)

data class TtsStatus(
    val initialized: Boolean = false,
    val hindiAvailable: Boolean = false,
    val missingVoiceData: Boolean = false,
    val lockedVoiceName: String? = null,
    val lockedVoiceLocale: String? = null,
    val error: String? = null
)

data class PipelineStats(
    val wsConnected: Boolean = false,
    val geminiConnected: Boolean = false,
    val micRecording: Boolean = false,
    val micRms: Float = 0f,
    val capturedChunks: Int = 0,
    val sentChunks: Int = 0,
    val receivedAudioChunks: Int = 0,
    val playedAudioChunks: Int = 0,
    val ttsFallbackCount: Int = 0,
    val reconnectCount: Int = 0,
    val activeVoiceSource: VoiceSource = VoiceSource.NONE
)

data class VerificationCheck(
    val id: String,
    val title: String,
    val hint: String,
    val passed: Boolean = false,
    val note: String? = null
)
