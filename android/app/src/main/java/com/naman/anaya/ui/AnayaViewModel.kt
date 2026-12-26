package com.naman.anaya.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.naman.anaya.actions.ActionResult
import com.naman.anaya.actions.AnayaActionExecutor
import com.naman.anaya.actions.PendingCallConfirmation
import com.naman.anaya.audio.AnayaAudioManager
import com.naman.anaya.audio.AnayaTtsEngine
import com.naman.anaya.logging.AnayaLogger
import com.naman.anaya.logging.LogCategory
import com.naman.anaya.logging.LogLevel
import com.naman.anaya.network.AnayaLiveClient
import com.naman.anaya.network.LiveEventListener
import com.naman.anaya.service.VoiceAssistantService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

class AnayaViewModel(application: Application) : AndroidViewModel(application), LiveEventListener {
    private val appCtx = application.applicationContext

    private val _state = MutableStateFlow(AssistantState.DISCONNECTED)
    val state: StateFlow<AssistantState> = _state.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _stats = MutableStateFlow(PipelineStats())
    val stats: StateFlow<PipelineStats> = _stats.asStateFlow()

    private val _micPermission = MutableStateFlow(MicPermissionState.UNKNOWN)
    val micPermission: StateFlow<MicPermissionState> = _micPermission.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _simulateOutputFailure = MutableStateFlow(false)
    val simulateOutputFailure: StateFlow<Boolean> = _simulateOutputFailure.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _pendingCall = MutableStateFlow<PendingCallConfirmation?>(null)
    val pendingCall: StateFlow<PendingCallConfirmation?> = _pendingCall.asStateFlow()

    private val actionExecutor = AnayaActionExecutor(appCtx)

    private val _checks = MutableStateFlow(
        listOf(
            VerificationCheck("A", "Hindi female TTS voice test", "Tap Voice Test to verify locked hi-IN female voice."),
            VerificationCheck("B", "Text conversation with spoken Hindi reply", "Send a Hindi/Hinglish text message and verify spoken reply."),
            VerificationCheck("C", "Live microphone conversation with Gemini", "Connect Live mic and speak Hindi/Hinglish."),
            VerificationCheck("D", "Multiple consecutive replies", "Confirm 2+ voice replies play sequentially without overlap."),
            VerificationCheck("E", "Disconnect and reconnect", "Disconnect active session and reconnect cleanly."),
            VerificationCheck("F", "Mic permission denied and restored", "Deny mic permission, see prompt, re-enable and connect."),
            VerificationCheck("G", "Audio output failure and TTS fallback", "Toggle Simulate Output Failure during Live turn.")
        )
    )
    val checks: StateFlow<List<VerificationCheck>> = _checks.asStateFlow()

    val logs = AnayaLogger.logs

    private var previousInteractionId: String? = null
    private var liveAssistantBuffer = StringBuilder()
    private var liveAssistantMsgId: String? = null
    private var liveUserBuffer = StringBuilder()
    private var liveUserMsgId: String? = null
    private var turnReceivedAudio = 0
    private var turnPlayedAudio = 0
    private var everConnected = false
    private var wasDenied = false
    private var consecutiveReplies = 0
    private var manualDisconnect = false

    private val ttsEngine = AnayaTtsEngine(appCtx) { speaking ->
        if (speaking) {
            _stats.value = _stats.value.copy(activeVoiceSource = VoiceSource.DEVICE_TTS)
            _state.value = AssistantState.SPEAKING
        } else if (!audioManager.isPlaying) {
            _stats.value = _stats.value.copy(activeVoiceSource = VoiceSource.NONE)
            _state.value = if (_stats.value.geminiConnected) AssistantState.LISTENING else AssistantState.DISCONNECTED
        }
    }
    val ttsStatus = ttsEngine.status

    private val audioManager = AnayaAudioManager(
        context = appCtx,
        scope = viewModelScope,
        onPcmCaptured = { b64 ->
            val sent = liveClient.sendPcmAudio(b64)
            _stats.value = _stats.value.copy(
                capturedChunks = _stats.value.capturedChunks + 1,
                sentChunks = _stats.value.sentChunks + if (sent) 1 else 0
            )
        },
        onMicRmsChanged = { rms ->
            _stats.value = _stats.value.copy(micRms = rms)
        },
        onSpeakingChanged = { speaking ->
            if (speaking) {
                _stats.value = _stats.value.copy(activeVoiceSource = VoiceSource.LIVE_PCM)
                _state.value = AssistantState.SPEAKING
            } else {
                _stats.value = _stats.value.copy(activeVoiceSource = VoiceSource.NONE)
                _state.value = if (_stats.value.geminiConnected) AssistantState.LISTENING else AssistantState.DISCONNECTED
            }
        },
        onChunkPlayed = {
            turnPlayedAudio++
            _stats.value = _stats.value.copy(playedAudioChunks = _stats.value.playedAudioChunks + 1)
        }
    )

    private val liveClient = AnayaLiveClient(this)

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == VoiceAssistantService.BROADCAST_STOP) {
                disconnect("notification_stop")
            }
        }
    }

    init {
        val filter = IntentFilter(VoiceAssistantService.BROADCAST_STOP)
        ContextCompat.registerReceiver(appCtx, stopReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun onMicPermissionResult(granted: Boolean) {
        _micPermission.value = if (granted) MicPermissionState.GRANTED else MicPermissionState.DENIED
        AnayaLogger.log(
            if (granted) LogLevel.OK else LogLevel.WARN,
            LogCategory.MIC,
            "Microphone permission status",
            if (granted) "granted" else "denied"
        )
        if (!granted) {
            wasDenied = true
            _error.value = "Microphone permission is required for Live voice. Please enable it in Android Settings."
        } else {
            if (wasDenied) markCheckPassed("F", "Permission restored")
            _error.value = null
            connectLive()
        }
    }

    fun connectLive() {
        manualDisconnect = false
        _error.value = null
        _state.value = AssistantState.CONNECTING

        val started = audioManager.startRecording()
        if (!started) {
            _state.value = AssistantState.ERROR
            _error.value = "Could not start Android AudioRecord."
            return
        }
        _stats.value = _stats.value.copy(micRecording = true)

        val svcIntent = Intent(appCtx, VoiceAssistantService::class.java).setAction(VoiceAssistantService.ACTION_START)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appCtx.startForegroundService(svcIntent)
        } else {
            appCtx.startService(svcIntent)
        }

        liveClient.connect()
    }

    fun disconnect(reason: String = "user_disconnect") {
        manualDisconnect = true
        liveClient.disconnect(reason)
        audioManager.stopRecording()
        audioManager.stopPlayback(reason)
        ttsEngine.stop(reason)
        appCtx.stopService(Intent(appCtx, VoiceAssistantService::class.java))
        resetTurnBuffers()
        _stats.value = _stats.value.copy(
            wsConnected = false,
            geminiConnected = false,
            micRecording = false,
            micRms = 0f,
            activeVoiceSource = VoiceSource.NONE
        )
        _state.value = AssistantState.DISCONNECTED
    }

    fun toggleMute() {
        val next = !_isMuted.value
        _isMuted.value = next
        audioManager.isMuted = next
        AnayaLogger.log(LogLevel.INFO, LogCategory.MIC, if (next) "Microphone muted" else "Microphone unmuted")
    }

    fun stopSpeaking() {
        audioManager.stopPlayback("manual_stop")
        ttsEngine.stop("manual_stop")
    }

    fun toggleSimulateOutputFailure() {
        val next = !_simulateOutputFailure.value
        _simulateOutputFailure.value = next
        audioManager.simulateOutputFailure = next
        AnayaLogger.log(
            if (next) LogLevel.WARN else LogLevel.INFO,
            LogCategory.AUDIO,
            if (next) "Test G armed: Live AudioTrack failure simulated" else "Test G disarmed: Normal playback restored"
        )
    }

    fun runVoiceTest() {
        val line = "नमस्ते नमन! मैं अनाया हूँ। मेरी हिंदी आवाज़ अब सही से काम कर रही है।"
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            _messages.value = _messages.value + ChatMessage(id = id, isUser = false, text = line, isTest = true)
            val ok = ttsEngine.speak(line, isTest = true)
            _messages.value = _messages.value.map {
                if (it.id == id) it.copy(spokenVia = if (ok) VoiceSource.DEVICE_TTS else VoiceSource.NONE) else it
            }
            if (ok) markCheckPassed("A", "Played via locked hi-IN female TTS")
            else _error.value = "Hindi TTS test failed. Install Hindi voice data in Android Text-to-Speech settings."
        }
    }

    fun sendTextMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        _error.value = null
        _messages.value = _messages.value + ChatMessage(id = UUID.randomUUID().toString(), isUser = true, text = text)
        _state.value = AssistantState.THINKING

        viewModelScope.launch {
            // Check for supported Android device command first (YouTube, apps, calls, torch, volume)
            val parsedIntent = liveClient.parseDeviceIntent(text)
            if (parsedIntent.action != "none") {
                handleDeviceAction(parsedIntent)
                return@launch
            }

            val history = _messages.value.filter { !it.isTest }.map { it.isUser to it.text }
            val result = liveClient.sendChatMessage(text, previousInteractionId, history)
            result.onSuccess { (reply, nextId) ->
                if (!nextId.isNullOrBlank()) previousInteractionId = nextId
                val msgId = UUID.randomUUID().toString()
                _messages.value = _messages.value + ChatMessage(id = msgId, isUser = false, text = reply)
                AnayaLogger.log(LogLevel.OK, LogCategory.GEMINI, "Final response text received (chat)", "chars=${reply.length}")

                val spoken = ttsEngine.speak(reply, isTest = false)
                _messages.value = _messages.value.map {
                    if (it.id == msgId) it.copy(spokenVia = if (spoken) VoiceSource.DEVICE_TTS else VoiceSource.NONE) else it
                }
                if (spoken) {
                    markCheckPassed("B", "Text reply spoken via locked hi-IN TTS")
                    consecutiveReplies++
                    if (consecutiveReplies >= 2) markCheckPassed("D", "$consecutiveReplies consecutive replies played")
                } else {
                    _error.value = "Reply received, but Hindi TTS could not speak it."
                }
            }.onFailure { err ->
                _error.value = err.message ?: "Failed to get response from Anaya."
                AnayaLogger.log(LogLevel.ERROR, LogCategory.GEMINI, "Text chat error", err.message)
                if (!_stats.value.geminiConnected) _state.value = AssistantState.DISCONNECTED
            }
        }
    }

    private suspend fun handleDeviceAction(intent: com.naman.anaya.actions.ParsedDeviceIntent) {
        when (val outcome = actionExecutor.handleIntent(intent)) {
            is ActionResult.Executed -> {
                speakAndAppendAssistant(outcome.spokenFeedback)
            }
            is ActionResult.NeedsCallConfirmation -> {
                _pendingCall.value = outcome.pending
                speakAndAppendAssistant(outcome.spokenPrompt)
            }
            is ActionResult.Failed -> {
                speakAndAppendAssistant(outcome.spokenFeedback)
            }
            ActionResult.NotAnAction -> Unit
        }
    }

    fun confirmPendingCall() {
        val pending = _pendingCall.value ?: return
        _pendingCall.value = null
        viewModelScope.launch {
            val outcome = actionExecutor.executeConfirmedCall(pending.phoneNumber)
            val feedback = when (outcome) {
                is ActionResult.Executed -> outcome.spokenFeedback
                is ActionResult.Failed -> outcome.spokenFeedback
                else -> "Action cancelled."
            }
            speakAndAppendAssistant(feedback)
        }
    }

    fun cancelPendingCall() {
        val pending = _pendingCall.value ?: return
        _pendingCall.value = null
        viewModelScope.launch {
            speakAndAppendAssistant("Theek hai Naman, ${pending.displayName} ko call cancel kar diya hai.")
        }
    }

    fun onCallPermissionsUpdated() {
        val current = _pendingCall.value ?: return
        if (current.needsContactsPermission) {
            val refreshed = actionExecutor.prepareCallConfirmation(current.displayName)
            if (refreshed is ActionResult.NeedsCallConfirmation) {
                _pendingCall.value = refreshed.pending
            }
        }
    }

    private suspend fun speakAndAppendAssistant(text: String) {
        val msgId = UUID.randomUUID().toString()
        _messages.value = _messages.value + ChatMessage(id = msgId, isUser = false, text = text)
        val ok = ttsEngine.speak(text, isTest = false)
        _messages.value = _messages.value.map {
            if (it.id == msgId) it.copy(spokenVia = if (ok) VoiceSource.DEVICE_TTS else VoiceSource.NONE) else it
        }
    }

    fun clearError() { _error.value = null }
    fun clearLogs() { AnayaLogger.clear() }

    private fun markCheckPassed(id: String, note: String) {
        _checks.value = _checks.value.map { if (it.id == id) it.copy(passed = true, note = note) else it }
    }

    private fun resetTurnBuffers() {
        liveAssistantBuffer.clear()
        liveAssistantMsgId = null
        liveUserBuffer.clear()
        liveUserMsgId = null
        turnReceivedAudio = 0
        turnPlayedAudio = 0
    }

    override fun onSocketOpened() {
        _stats.value = _stats.value.copy(wsConnected = true)
    }

    override fun onGeminiConnected(model: String, voice: String) {
        if (everConnected) {
            _stats.value = _stats.value.copy(geminiConnected = true, reconnectCount = _stats.value.reconnectCount + 1)
            markCheckPassed("E", "Reconnected cleanly")
        } else {
            everConnected = true
            _stats.value = _stats.value.copy(geminiConnected = true)
        }
        _state.value = AssistantState.LISTENING
    }

    override fun onInputTranscript(text: String) {
        liveUserBuffer.append(text)
        val merged = liveUserBuffer.toString().trim()
        val id = liveUserMsgId ?: UUID.randomUUID().toString().also {
            liveUserMsgId = it
            _messages.value = _messages.value + ChatMessage(id = it, isUser = true, text = merged)
        }
        _messages.value = _messages.value.map { if (it.id == id) it.copy(text = merged) else it }
        if (_state.value != AssistantState.SPEAKING) _state.value = AssistantState.THINKING
    }

    override fun onOutputTranscript(text: String) { appendAssistantLive(text) }
    override fun onTextPart(text: String) { appendAssistantLive(text) }

    private fun appendAssistantLive(text: String) {
        liveAssistantBuffer.append(text)
        val merged = liveAssistantBuffer.toString().trim()
        val id = liveAssistantMsgId ?: UUID.randomUUID().toString().also {
            liveAssistantMsgId = it
            _messages.value = _messages.value + ChatMessage(id = it, isUser = false, text = merged)
        }
        _messages.value = _messages.value.map { if (it.id == id) it.copy(text = merged) else it }
    }

    override fun onAudioChunk(base64Pcm: String) {
        turnReceivedAudio++
        _stats.value = _stats.value.copy(receivedAudioChunks = _stats.value.receivedAudioChunks + 1)
        audioManager.enqueuePcmChunk(base64Pcm)
    }

    override fun onInterrupted() {
        audioManager.stopPlayback("interrupted")
        resetTurnBuffers()
        if (_stats.value.geminiConnected) _state.value = AssistantState.LISTENING
    }

    override fun onTurnComplete() {
        val userTranscript = liveUserBuffer.toString().trim()
        val finalText = liveAssistantBuffer.toString().trim()
        val msgId = liveAssistantMsgId
        val rx = turnReceivedAudio
        val played = turnPlayedAudio
        resetTurnBuffers()

        // Also check spoken Live voice transcripts for safe Android device actions
        if (userTranscript.isNotEmpty()) {
            viewModelScope.launch {
                val parsed = liveClient.parseDeviceIntent(userTranscript)
                if (parsed.action != "none") {
                    AnayaLogger.log(
                        LogLevel.OK,
                        LogCategory.SYSTEM,
                        "Detected voice command in Live turn",
                        "action=${parsed.action}"
                    )
                    handleDeviceAction(parsed)
                }
            }
        }

        if (finalText.isNotEmpty() && (rx == 0 || played == 0)) {
            AnayaLogger.log(
                LogLevel.WARN,
                LogCategory.TTS,
                "Triggering Android Hindi TTS fallback",
                "rx=$rx played=$played"
            )
            _stats.value = _stats.value.copy(ttsFallbackCount = _stats.value.ttsFallbackCount + 1)
            viewModelScope.launch {
                val ok = ttsEngine.speak(finalText, isTest = false)
                if (msgId != null) {
                    _messages.value = _messages.value.map {
                        if (it.id == msgId) it.copy(spokenVia = if (ok) VoiceSource.DEVICE_TTS else VoiceSource.NONE) else it
                    }
                }
                if (ok) {
                    markCheckPassed("G", "Fallback succeeded via device hi-IN TTS")
                    consecutiveReplies++
                    if (consecutiveReplies >= 2) markCheckPassed("D", "$consecutiveReplies consecutive replies played")
                }
            }
        } else if (played > 0) {
            if (msgId != null) {
                _messages.value = _messages.value.map {
                    if (it.id == msgId) it.copy(spokenVia = VoiceSource.LIVE_PCM) else it
                }
            }
            markCheckPassed("C", "Two-way Gemini Live audio played")
            consecutiveReplies++
            if (consecutiveReplies >= 2) markCheckPassed("D", "$consecutiveReplies consecutive replies played")
        }
    }

    override fun onError(code: String, message: String) {
        _error.value = "$code: $message"
    }

    override fun onClosed(reason: String) {
        _stats.value = _stats.value.copy(wsConnected = false, geminiConnected = false, micRecording = false)
        audioManager.stopRecording()
        appCtx.stopService(Intent(appCtx, VoiceAssistantService::class.java))
        if (!manualDisconnect) {
            _state.value = AssistantState.ERROR
            _error.value = "Connection lost: $reason"
        } else {
            _state.value = AssistantState.DISCONNECTED
        }
    }

    override fun onCleared() {
        try { appCtx.unregisterReceiver(stopReceiver) } catch (_: Exception) {}
        liveClient.disconnect("viewmodel_cleared")
        audioManager.releaseAll()
        ttsEngine.shutdown()
        super.onCleared()
    }
}
